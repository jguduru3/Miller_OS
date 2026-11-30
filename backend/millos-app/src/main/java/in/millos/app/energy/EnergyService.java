package in.millos.app.energy;

import in.millos.app.audit.AuditService;
import in.millos.domain.admin.SettingsCatalog;
import in.millos.domain.energy.EnergyRuleViolation;
import in.millos.domain.energy.EnergyRules;
import in.millos.domain.energy.EnergyRules.Day;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Meters and their daily readings, and what they mean: units per day by source, kWh per tonne of paddy milled against the
 * mill's target, cost at the mill's tariff (energy charge, demand charge, diesel), solar share, and unusual days.
 */
@Service
public class EnergyService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public EnergyService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record MeterRequest(UUID plantId, String code, String kind, String consumerNo, BigDecimal multiplier, BigDecimal openingKwh) {}
  public record ReplaceRequest(String reason, String newCode, BigDecimal multiplier, BigDecimal openingKwh) {}
  public record ReadingRequest(LocalDate readingDate, BigDecimal registerKwh, BigDecimal dieselLitres) {}

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }
  private static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

  /** A mill setting in the energy group, or its default. */
  BigDecimal setting(String key) {
    String v = jdbc.sql("select value ->> ? from tenant_setting where key = 'energy'").param(key).query(String.class).optional().orElse(null);
    return v != null ? new BigDecimal(v) : (BigDecimal) SettingsCatalog.find("energy", key).orElseThrow().defaultValue();
  }

  // ---------------------------------------------------------------- meters and readings

  @Transactional(readOnly = true)
  public List<Map<String, Object>> meters(UUID plantId) {
    return jdbc.sql("""
        select m.id, m.code, m.kind, m.consumer_no as "consumerNo", m.multiplier, m.opening_kwh as "openingKwh", m.status, m.replaced_reason as "replacedReason",
               r.reading_date as "lastReadingDate", r.register_kwh as "lastRegisterKwh"
        from energy_meter m left join lateral (select reading_date, register_kwh from energy_meter_reading x where x.meter_id = m.id order by reading_date desc limit 1) r on true
        where m.plant_id = ? order by m.status, m.kind, m.code""").param(plantId).query().listOfRows();
  }

  @Transactional
  public Map<String, Object> addMeter(MeterRequest r, Authentication who) {
    String code = trim(r.code()) == null ? null : r.code().trim().toUpperCase().replaceAll("\\s+", "-");
    if (code == null || !code.matches("[A-Z0-9][A-Z0-9-]{0,23}")) throw new EnergyRuleViolation("Meter code: letters, digits and dashes, for example HT-1");
    String kind = r.kind() == null ? null : r.kind().trim().toUpperCase();
    if (!EnergyRules.KINDS.contains(kind)) throw new EnergyRuleViolation("A meter is GRID, SOLAR or DG (diesel generator)");
    BigDecimal mf = r.multiplier() == null ? BigDecimal.ONE : r.multiplier();
    if (mf.signum() <= 0 || mf.compareTo(BigDecimal.valueOf(10000)) > 0) throw new EnergyRuleViolation("The multiplying factor must be between 0 and 10,000 (1 for a direct meter)");
    BigDecimal open = r.openingKwh() == null ? BigDecimal.ZERO : r.openingKwh();
    if (open.signum() < 0) throw new EnergyRuleViolation("The opening register cannot be negative");
    if (jdbc.sql("select count(*) from plant where id = ?").param(r.plantId()).query(Long.class).single() == 0) throw new EnergyNotFound("Plant " + r.plantId() + " not found");
    if (jdbc.sql("select count(*) from energy_meter where code = ?").param(code).query(Long.class).single() > 0) throw new EnergyRuleViolation("Meter " + code + " already exists");
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into energy_meter(id, tenant_id, plant_id, code, kind, consumer_no, multiplier, opening_kwh, created_by) values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?)")
        .params(id, r.plantId(), code, kind, trim(r.consumerNo()), mf, open, who.getName()).update();
    audit.record(who.getName(), "energy.meter.add", code, null, kind + " · MF " + mf.stripTrailingZeros().toPlainString() + " · opening " + open.stripTrailingZeros().toPlainString(), null);
    return Map.of("id", id, "code", code);
  }

  /** A replaced meter keeps its history; the new one (same kind and consumer number) starts from its own opening register. */
  @Transactional
  public Map<String, Object> replace(UUID meterId, ReplaceRequest r, Authentication who) {
    Map<String, Object> m = jdbc.sql("select id, plant_id, code, kind, consumer_no, status from energy_meter where id = ? for update").param(meterId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new EnergyNotFound("Meter " + meterId + " not found"));
    if (!"ACTIVE".equals(m.get("status"))) throw new EnergyRuleViolation("Meter " + m.get("code") + " was already replaced");
    if (r.reason() == null || r.reason().trim().length() < 10) throw new EnergyRuleViolation("Give the reason for replacing the meter (at least 10 characters)");
    jdbc.sql("update energy_meter set status = 'REPLACED', replaced_reason = ? where id = ?").params(r.reason().trim(), meterId).update();
    Map<String, Object> created = addMeter(new MeterRequest((UUID) m.get("plant_id"), r.newCode(), (String) m.get("kind"), (String) m.get("consumer_no"), r.multiplier(), r.openingKwh()), who);
    audit.record(who.getName(), "energy.meter.replace", (String) m.get("code"), "ACTIVE", "replaced by " + created.get("code"), r.reason().trim());
    return created;
  }

  @Transactional
  public Map<String, Object> recordReading(UUID meterId, ReadingRequest r, Authentication who) {
    Map<String, Object> m = jdbc.sql("select id, code, kind, status, multiplier, opening_kwh from energy_meter where id = ? for update").param(meterId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new EnergyNotFound("Meter " + meterId + " not found"));
    if (!"ACTIVE".equals(m.get("status"))) throw new EnergyRuleViolation("Meter " + m.get("code") + " was replaced; read the new meter");
    LocalDate date = r.readingDate() == null ? today() : r.readingDate();
    Map<String, Object> last = jdbc.sql("select reading_date, register_kwh from energy_meter_reading where meter_id = ? order by reading_date desc limit 1").param(meterId)
        .query().listOfRows().stream().findFirst().orElse(null);
    LocalDate lastDate = last == null ? null : ((Date) last.get("reading_date")).toLocalDate();
    BigDecimal lastReg = last == null ? (BigDecimal) m.get("opening_kwh") : (BigDecimal) last.get("register_kwh");
    EnergyRules.requireReading((String) m.get("kind"), lastDate, lastReg, date, r.registerKwh(), r.dieselLitres(), today());
    jdbc.sql("insert into energy_meter_reading(tenant_id, meter_id, reading_date, register_kwh, diesel_litres, read_by) values (current_tenant(), ?, ?, ?, ?, ?)")
        .params(meterId, Date.valueOf(date), r.registerKwh(), r.dieselLitres(), who.getName()).update();
    BigDecimal units = EnergyRules.units(lastReg, r.registerKwh(), (BigDecimal) m.get("multiplier"));
    return Map.of("meterId", meterId, "readingDate", date.toString(), "kwh", units);
  }

  // ---------------------------------------------------------------- analysis

  /**
   * Day by day for the period (with flags against the previous 14 days), totals, cost at the mill's tariff, and grid and solar
   * meters not read since before yesterday (a standby generator is read when it runs, so it is not chased).
   */
  @Transactional(readOnly = true)
  public Map<String, Object> summary(UUID plantId, LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) throw new EnergyRuleViolation("Choose a period: from date on or before to date");
    if (to.toEpochDay() - from.toEpochDay() > 366) throw new EnergyRuleViolation("Choose at most one year at a time");
    LocalDate since = from.minusDays(14);
    Map<LocalDate, Map<String, Object>> energy = new LinkedHashMap<>();
    jdbc.sql("""
        select reading_date, sum(grid_kwh) as grid, sum(solar_kwh) as solar, sum(dg_kwh) as dg, sum(diesel_litres) as diesel
        from energy_day where plant_id = ? and reading_date between ? and ? group by reading_date""").params(plantId, Date.valueOf(since), Date.valueOf(to))
        .query().listOfRows().forEach(r -> energy.put(((Date) r.get("reading_date")).toLocalDate(), r));
    Map<LocalDate, BigDecimal> milled = new LinkedHashMap<>();
    jdbc.sql("""
        select (m.occurred_at at time zone 'Asia/Kolkata')::date as day,
               sum(case when m.kind = 'INPUT' then m.kg when m.kind = 'REVERSAL' and r.kind = 'INPUT' then -m.kg else 0 end) / 1000.0 as mt
        from lot_movement m join production_lot l on l.id = m.lot_id left join lot_movement r on r.tenant_id = m.tenant_id and r.id = m.reverses_id
        where l.plant_id = ? and l.kind = 'MILLING' and (m.occurred_at at time zone 'Asia/Kolkata')::date between ? and ? group by 1""")
        .params(plantId, Date.valueOf(since), Date.valueOf(to)).query().listOfRows().forEach(r -> milled.put(((Date) r.get("day")).toLocalDate(), (BigDecimal) r.get("mt")));

    List<Day> all = new ArrayList<>();
    for (LocalDate d = since; !d.isAfter(to); d = d.plusDays(1)) {
      Map<String, Object> e = energy.get(d);
      if (e == null && !milled.containsKey(d)) continue;
      BigDecimal grid = e == null ? BigDecimal.ZERO : (BigDecimal) e.get("grid"), solar = e == null ? BigDecimal.ZERO : (BigDecimal) e.get("solar"), dg = e == null ? BigDecimal.ZERO : (BigDecimal) e.get("dg");
      all.add(new Day(d, grid.add(solar).add(dg), milled.getOrDefault(d, BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP), dg, e == null ? BigDecimal.ZERO : (BigDecimal) e.get("diesel")));
    }
    List<Map<String, Object>> days = new ArrayList<>();
    BigDecimal grid = BigDecimal.ZERO, solar = BigDecimal.ZERO, dg = BigDecimal.ZERO, diesel = BigDecimal.ZERO, mt = BigDecimal.ZERO;
    for (Day d : all) {
      if (d.date().isBefore(from)) continue;
      Map<String, Object> e = energy.get(d.date());
      BigDecimal g = e == null ? BigDecimal.ZERO : (BigDecimal) e.get("grid"), s = e == null ? BigDecimal.ZERO : (BigDecimal) e.get("solar");
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("date", d.date().toString()); row.put("gridKwh", g); row.put("solarKwh", s); row.put("dgKwh", d.dgKwh()); row.put("dieselLitres", d.dieselLitres());
      row.put("kwh", d.kwh()); row.put("milledMt", d.milledMt()); row.put("kwhPerMt", EnergyRules.intensity(d.kwh(), d.milledMt()));
      row.put("flags", e == null ? List.of("NO_READING") : EnergyRules.flags(d, all));
      days.add(row);
      grid = grid.add(g); solar = solar.add(s); dg = dg.add(d.dgKwh()); diesel = diesel.add(d.dieselLitres()); mt = mt.add(d.milledMt());
    }
    int periodDays = (int) (to.toEpochDay() - from.toEpochDay() + 1);
    EnergyRules.Cost cost = EnergyRules.cost(grid, setting("gridRatePerKwh"), setting("contractDemandKva"), setting("demandChargePerKvaMonth"), periodDays,
        diesel, setting("dieselPricePerLitre"), mt);
    BigDecimal total = grid.add(solar).add(dg);
    Map<String, Object> totals = new LinkedHashMap<>();
    totals.put("gridKwh", grid); totals.put("solarKwh", solar); totals.put("dgKwh", dg); totals.put("dieselLitres", diesel); totals.put("kwh", total); totals.put("milledMt", mt);
    totals.put("kwhPerMt", EnergyRules.intensity(total, mt)); totals.put("targetKwhPerMt", setting("targetKwhPerMt")); totals.put("solarSharePct", EnergyRules.solarSharePct(solar, total));
    totals.put("cost", cost);
    List<Map<String, Object>> unread = jdbc.sql("""
        select m.code, m.kind, max(r.reading_date) as "lastReadingDate" from energy_meter m left join energy_meter_reading r on r.meter_id = m.id
        where m.plant_id = ? and m.status = 'ACTIVE' and m.kind <> 'DG' group by m.id, m.code, m.kind having coalesce(max(r.reading_date), date '1900-01-01') < ?""")
        .params(plantId, Date.valueOf(today().minusDays(1))).query().listOfRows();
    return Map.of("days", days, "totals", totals, "metersNotRead", unread);
  }

  public static class EnergyNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public EnergyNotFound(String message) { super(message); }
  }
}
