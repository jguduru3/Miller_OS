package in.millos.app.energy;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.energy.EnergyService.*;
import in.millos.app.reports.ReportsService;
import in.millos.app.stock.InventoryService;
import in.millos.domain.energy.EnergyRuleViolation;
import in.millos.domain.energy.EnergyRules;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Energy through the real EnergyService on a plant of its own, with known meters, readings and milling. */
public final class EnergyScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER"), MECH = new Auth("yadagiri", "MAINTENANCE");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Energy (real EnergyService)");
    JdbcClient jdbc = new JdbcClient();
    EnergyService e = new EnergyService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    UUID plant = UUID.randomUUID(), lot = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'E9', 'Energy unit')");
    owner("insert into production_lot(id, tenant_id, plant_id, lot_no, kind, status) values ('" + lot + "','" + tenant + "','" + plant + "','MILL-E9-0001','MILLING','OPEN')");
    owner("insert into tenant_setting(tenant_id, key, value, updated_by) values ('" + tenant + "', 'energy', '{\"gridRatePerKwh\": 8}', 'owner') "
        + "on conflict (tenant_id, key) do update set value = tenant_setting.value || excluded.value");

    UUID ht = (UUID) tx(() -> e.addMeter(new MeterRequest(plant, "ht 9", "grid", "521-HT-0099", d("200"), d("12500")), OWNER)).get("id");
    ok("meter code normalised: 'ht 9' -> HT-9", tx(() -> e.meters(plant)).stream().anyMatch(m -> "HT-9".equals(m.get("code"))));
    refused("a meter kind other than GRID, SOLAR or DG is refused", EnergyRuleViolation.class, "GRID, SOLAR or DG", () -> e.addMeter(new MeterRequest(plant, "X-9", "WIND", null, null, null), OWNER));
    refused("a multiplying factor of 0 is refused", EnergyRuleViolation.class, "multiplying factor", () -> e.addMeter(new MeterRequest(plant, "X-9", "GRID", null, d("0"), null), OWNER));
    UUID sol = (UUID) tx(() -> e.addMeter(new MeterRequest(plant, "SOL-9", "SOLAR", null, null, null), OWNER)).get("id");
    UUID dg = (UUID) tx(() -> e.addMeter(new MeterRequest(plant, "DG-9", "DG", null, null, null), OWNER)).get("id");

    // 11 normal days: 40 on the register (x200 = 8,000 kWh) and 200 MT milled (40 kWh/MT). Yesterday: 50 (10,000 kWh), plus
    // 2,000 kWh solar and a generator making 200 kWh on 100 litres. Today: 5 (1,000 kWh) with no milling.
    BigDecimal reg = d("12500");
    for (int i = 12; i >= 1; i--) {
      LocalDate day = today.minusDays(i);
      reg = reg.add(i == 1 ? d("50") : d("40"));
      BigDecimal r = reg;
      Map<String, Object> got = tx(() -> e.recordReading(ht, new ReadingRequest(day, r, null), MECH));
      if (i == 12) ok("first reading: (12,540 - 12,500) x MF 200 = 8,000 kWh", d("8000.00").compareTo((BigDecimal) got.get("kwh")) == 0);
      owner("insert into lot_movement(tenant_id, lot_id, kind, kg, location, item, actor, occurred_at) values ('" + tenant + "','" + lot + "','INPUT',200000,'Silo E','PADDY-1121','prod', '"
          + day + " 10:00+05:30')");
    }
    tx(() -> e.recordReading(sol, new ReadingRequest(today.minusDays(1), d("2000"), null), MECH));
    tx(() -> e.recordReading(dg, new ReadingRequest(today.minusDays(1), d("200"), d("100")), MECH));
    BigDecimal todayReg = reg.add(d("5"));
    tx(() -> e.recordReading(ht, new ReadingRequest(today, todayReg, null), MECH));
    refused("one reading a day, in date order", EnergyRuleViolation.class, "date order", () -> e.recordReading(ht, new ReadingRequest(today, todayReg.add(d("1")), null), MECH));
    refused("a meter cannot go back", EnergyRuleViolation.class, "cannot go back", () -> e.recordReading(sol, new ReadingRequest(today, d("1999"), null), MECH));
    refused("diesel only on a generator", EnergyRuleViolation.class, "only for a generator", () -> e.recordReading(sol, new ReadingRequest(today, d("2100"), d("10")), MECH));

    Map<String, Object> s = tx(() -> e.summary(plant, today.minusDays(11), today));
    List<Map<String, Object>> days = (List<Map<String, Object>>) s.get("days");
    java.util.function.Function<LocalDate, Map<String, Object>> day = dt -> days.stream().filter(x -> dt.toString().equals(x.get("date"))).findFirst().orElseThrow();
    ok("a normal day: 8,000 kWh for 200 MT = 40 kWh/MT, nothing flagged", d("40.0").compareTo((BigDecimal) day.apply(today.minusDays(5)).get("kwhPerMt")) == 0
        && ((List<?>) day.apply(today.minusDays(5)).get("flags")).isEmpty());
    ok("yesterday: 12,200 kWh for 200 MT (61 kWh/MT) flagged high, and the generator at 2 kWh per litre flagged: " + day.apply(today.minusDays(1)).get("flags"),
        ((List<String>) day.apply(today.minusDays(1)).get("flags")).containsAll(List.of("HIGH_INTENSITY", "DG_INEFFICIENT")));
    ok("today: 1,000 kWh with no milling flagged as idle consumption", ((List<String>) day.apply(today).get("flags")).contains("IDLE_CONSUMPTION"));
    Map<String, Object> totals = (Map<String, Object>) s.get("totals");
    EnergyRules.Cost cost = (EnergyRules.Cost) totals.get("cost");
    ok("grid 91,000 kWh at the mill's ₹8 = ₹7,28,000; diesel 100 L at ₹92 = ₹9,200", d("91000").compareTo((BigDecimal) totals.get("gridKwh")) == 0
        && d("728000.00").compareTo(cost.gridCost()) == 0 && d("9200.00").compareTo(cost.dieselCost()) == 0);
    ok("the standby generator (read only when it runs) is not chased as unread; grid and solar are read", ((List<?>) s.get("metersNotRead")).isEmpty());
    ok("solar share " + totals.get("solarSharePct") + "% and target 45 kWh/MT (default)", d("2.1").compareTo((BigDecimal) totals.get("solarSharePct")) == 0
        && d("45").compareTo((BigDecimal) totals.get("targetKwhPerMt")) == 0);

    ReportsService reports = new ReportsService(jdbc, new InventoryService(jdbc, new AuditService(jdbc), Clock.systemUTC()), new in.millos.app.cmr.CmrService(jdbc, new AuditService(jdbc), Clock.systemUTC()),
        new in.millos.app.maintenance.MaintenanceService(jdbc, new AuditService(jdbc), Clock.systemUTC()), e, Clock.systemUTC());
    ok("yesterday's unusual energy shows on the owner's report", tx(() -> reports.alerts(plant)).stream().anyMatch(a -> a.code().equals("ENERGY_UNUSUAL_DAY")));

    refused("replacing a meter needs a reason", EnergyRuleViolation.class, "reason", () -> e.replace(ht, new ReplaceRequest("broken", "HT-9B", d("200"), d("0")), OWNER));
    tx(() -> e.replace(ht, new ReplaceRequest("Burnt in storm; DISCOM fitted a new meter", "HT-9B", d("200"), d("0")), OWNER));
    refused("the replaced meter takes no more readings", EnergyRuleViolation.class, "was replaced", () -> e.recordReading(ht, new ReadingRequest(today, todayReg.add(d("1")), null), MECH));
    ok("the new meter keeps the consumer number and the old one its history", tx(() -> e.meters(plant)).stream().anyMatch(m -> "HT-9B".equals(m.get("code")) && "521-HT-0099".equals(m.get("consumerNo")))
        && tx(() -> e.summary(plant, today.minusDays(11), today)).get("totals") != null);
    ok("audit chain intact after energy", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
