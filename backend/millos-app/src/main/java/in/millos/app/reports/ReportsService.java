package in.millos.app.reports;

import in.millos.app.cmr.CmrService;
import in.millos.app.maintenance.MaintenanceService;
import in.millos.app.energy.EnergyService;
import in.millos.app.stock.InventoryService;
import in.millos.domain.yield.Fraction;
import in.millos.domain.production.OutputItems;
import in.millos.domain.reports.Alert;
import in.millos.domain.reports.DailySummary;
import in.millos.domain.reports.LotMargin;
import in.millos.domain.reports.ReportRuleViolation;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the owner looks at: alerts that need a decision, gross margin per milling lot, and the day's summary (with a
 * message to share). Read-only; every figure comes from the same records the modules write.
 */
@Service
public class ReportsService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  static final int PRICE_WINDOW_DAYS = 90;
  static final BigDecimal TEN = BigDecimal.TEN, THOUSAND = BigDecimal.valueOf(1000);
  private final JdbcClient jdbc;
  private final InventoryService inventory;
  private final CmrService cmr;
  private final MaintenanceService maintenance;
  private final EnergyService energy;
  private final Clock clock;

  public ReportsService(JdbcClient jdbc, InventoryService inventory, CmrService cmr, MaintenanceService maintenance, EnergyService energy, Clock clock) {
    this.jdbc = jdbc; this.inventory = inventory; this.cmr = cmr; this.maintenance = maintenance; this.energy = energy; this.clock = clock;
  }

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }
  private double hoursSince(Object ts) { return ts == null ? 0 : Duration.between(((Timestamp) ts).toInstant(), Instant.now(clock)).toMinutes() / 60.0; }
  private static BigDecimal dec(Object o) { return o == null ? BigDecimal.ZERO : (BigDecimal) o; }
  private static long num(Object o) { return o == null ? 0 : ((Number) o).longValue(); }

  // ---------------------------------------------------------------- alerts

  /** Everything waiting for the owner at this plant, most urgent first. */
  @Transactional(readOnly = true)
  public List<Alert> alerts(UUID plantId) {
    List<Alert> out = new ArrayList<>();
    LocalDate today = today();
    Map<String, Object> rec = jdbc.sql("""
        select count(*) filter (where invoice_date < ?) as c90, coalesce(sum(total - settled) filter (where invoice_date < ?), 0) as a90,
               count(*) filter (where invoice_date < ? and invoice_date >= ?) as c60, coalesce(sum(total - settled) filter (where invoice_date < ? and invoice_date >= ?), 0) as a60
        from invoice_balance where plant_id = ? and total - settled > 0""")
        .params(Date.valueOf(today.minusDays(90)), Date.valueOf(today.minusDays(90)), Date.valueOf(today.minusDays(60)), Date.valueOf(today.minusDays(90)),
            Date.valueOf(today.minusDays(60)), Date.valueOf(today.minusDays(90)), plantId).query().singleRow();
    out.add(new Alert("RECEIVABLE_OVER_90", Alert.Severity.HIGH, num(rec.get("c90")), dec(rec.get("a90")), "accounts"));
    out.add(new Alert("RECEIVABLE_61_90", Alert.Severity.MEDIUM, num(rec.get("c60")), dec(rec.get("a60")), "accounts"));

    Map<String, Object> credit = jdbc.sql("""
        select count(*) as c, coalesce(sum(ci.outstanding - p.credit_limit_inr), 0) as a from customer_invoiced ci join party p on p.id = ci.customer_id
        where p.credit_limit_inr is not null and ci.outstanding > p.credit_limit_inr""").query().singleRow();
    out.add(new Alert("CREDIT_OVER_LIMIT", Alert.Severity.MEDIUM, num(credit.get("c")), dec(credit.get("a")), "sales"));

    Map<String, Object> pay = jdbc.sql("select count(*) as c, coalesce(sum(amount), 0) as a, min(requested_at) as oldest from payment where plant_id = ? and status = 'PENDING'")
        .param(plantId).query().singleRow();
    out.add(new Alert("PAYMENTS_PENDING", Alert.waiting(hoursSince(pay.get("oldest"))), num(pay.get("c")), dec(pay.get("a")), "accounts"));

    Map<String, Object> counts = jdbc.sql("select count(*) as c, coalesce(sum(abs(variance_value)), 0) as a, min(counted_at) as oldest from stock_count where plant_id = ? and status = 'PENDING'")
        .param(plantId).query().singleRow();
    out.add(new Alert("COUNTS_PENDING", Alert.waiting(hoursSince(counts.get("oldest"))), num(counts.get("c")), dec(counts.get("a")), "stock"));

    Map<String, Object> manual = jdbc.sql("select count(*) as c, min(stage_at) as oldest from gate_token where plant_id = ? and manual_pending")
        .param(plantId).query().singleRow();
    out.add(new Alert("MANUAL_WEIGHTS_PENDING", Alert.waiting(hoursSince(manual.get("oldest"))), num(manual.get("c")), null, "gate"));

    Map<String, Object> quotes = jdbc.sql("select count(*) as c, coalesce(sum(total), 0) as a from sales_order where plant_id = ? and status = 'QUOTATION' and created_at < now() - interval '2 days'")
        .param(plantId).query().singleRow();
    out.add(new Alert("QUOTATIONS_WAITING", Alert.Severity.LOW, num(quotes.get("c")), dec(quotes.get("a")), "sales"));

    long held = jdbc.sql("select count(*) from production_lot where plant_id = ? and qc_lot_state(id) = 'HELD'").param(plantId).query(Long.class).single();
    out.add(new Alert("QC_HOLDS", Alert.Severity.MEDIUM, held, null, "qc"));

    long exceptions = jdbc.sql("select count(*) from production_lot where plant_id = ? and status = 'CLOSED' and close_reason is not null and closed_at > now() - interval '7 days'")
        .param(plantId).query(Long.class).single();
    out.add(new Alert("MASS_BALANCE_EXCEPTIONS", Alert.Severity.MEDIUM, exceptions, null, "production"));

    long silent = jdbc.sql("""
        select count(*) from device d where d.plant_id = ? and d.kind = 'WEIGHBRIDGE'
          and device_is_active(d.code)
          and (d.last_seen_at is null or d.last_seen_at < now() - interval '24 hours')""").param(plantId).query(Long.class).single();
    out.add(new Alert("WEIGHBRIDGE_SILENT", Alert.Severity.MEDIUM, silent, null, "weighbridges"));

    // CMR is per mill, not per plant: agreements at high risk of missing their deadline, and depot results not recorded after a week.
    List<CmrService.AgreementRisk> atRisk = cmr.controlTower().stream().filter(x -> x.position().risk() == in.millos.domain.cmr.CmrRisk.HIGH).toList();
    out.add(new Alert("CMR_AT_RISK", Alert.Severity.HIGH, atRisk.size(), null,
        atRisk.stream().map(x -> x.position().balanceMt()).reduce(BigDecimal.ZERO, BigDecimal::add), "cmr"));
    long unrecorded = jdbc.sql("select count(*) from cmr_ack where result = 'PENDING' and delivered_on < ?").param(Date.valueOf(today.minusDays(7))).query(Long.class).single();
    out.add(new Alert("CMR_RESULTS_PENDING", Alert.Severity.MEDIUM, unrecorded, null, "cmr"));

    // Maintenance: statutory certificates (boiler, weighbridge stamping) first, then other upkeep, and machines stopped now.
    List<Map<String, Object>> tasks = maintenance.tasks(plantId);
    out.add(new Alert("STATUTORY_OVERDUE", Alert.Severity.HIGH, tasks.stream().filter(t -> Boolean.TRUE.equals(t.get("statutory")) && "OVERDUE".equals(t.get("status"))).count(), null, "maintenance"));
    out.add(new Alert("STATUTORY_DUE_SOON", Alert.Severity.MEDIUM, tasks.stream().filter(t -> Boolean.TRUE.equals(t.get("statutory")) && "DUE_SOON".equals(t.get("status"))).count(), null, "maintenance"));
    out.add(new Alert("MAINTENANCE_OVERDUE", Alert.Severity.MEDIUM, tasks.stream().filter(t -> !Boolean.TRUE.equals(t.get("statutory")) && "OVERDUE".equals(t.get("status"))).count(), null, "maintenance"));
    long stopped = jdbc.sql("select count(*) from breakdown b join machine m on m.id = b.machine_id where m.plant_id = ? and b.ended_at is null and b.severity = 'STOPPED'").param(plantId).query(Long.class).single();
    out.add(new Alert("MACHINES_STOPPED", Alert.Severity.HIGH, stopped, null, "maintenance"));

    // Energy: yesterday unusual against the mill's recent normal, and meters not read since before yesterday.
    @SuppressWarnings("unchecked")
    Map<String, Object> en = energy.summary(plantId, today.minusDays(1), today.minusDays(1));
    List<Map<String, Object>> enDays = (List<Map<String, Object>>) en.get("days");
    long unusual = enDays.stream().filter(d -> ((List<String>) d.get("flags")).stream().anyMatch(f -> !"NO_READING".equals(f))).count();
    out.add(new Alert("ENERGY_UNUSUAL_DAY", Alert.Severity.MEDIUM, unusual, null, "energy"));
    out.add(new Alert("ENERGY_METERS_NOT_READ", Alert.Severity.LOW, ((List<?>) en.get("metersNotRead")).size(), null, "energy"));

    // Credit and debit notes asked for and waiting for the owner or mill manager.
    Map<String, Object> notes = jdbc.sql("select count(*) as c, coalesce(sum(total) filter (where kind = 'CREDIT'), 0) as a from sales_note where plant_id = ? and status = 'REQUESTED'").param(plantId).query().singleRow();
    out.add(new Alert("NOTES_TO_APPROVE", Alert.Severity.MEDIUM, num(notes.get("c")), dec(notes.get("a")), "notes"));

    // Labour: wage sheets prepared and waiting for the owner's approval (workers are waiting for their pay).
    Map<String, Object> drafts = jdbc.sql("select count(*) as c, coalesce(sum(net), 0) as a from wage_sheet where plant_id = ? and status = 'DRAFT'").param(plantId).query().singleRow();
    out.add(new Alert("WAGE_SHEETS_TO_APPROVE", Alert.Severity.MEDIUM, num(drafts.get("c")), dec(drafts.get("a")), "labour"));

    List<Map<String, Object>> ageing = inventory.ageing(plantId);
    BigDecimal oldMt = ageing.stream().map(a -> dec(a.get("over180"))).reduce(BigDecimal.ZERO, BigDecimal::add);
    out.add(new Alert("STOCK_OVER_180", Alert.Severity.MEDIUM, ageing.stream().filter(a -> dec(a.get("over180")).signum() > 0).count(), null, oldMt, "stock"));
    out.add(new Alert("BELOW_MINIMUM", Alert.Severity.MEDIUM, inventory.minimums(plantId).stream().filter(m -> Boolean.TRUE.equals(m.get("below"))).count(), null, "stock"));
    return Alert.ordered(out);
  }

  // ---------------------------------------------------------------- lot margins

  /** Gross margin of milling lots closed in the period: outputs at recent selling prices against paddy at recent landed cost. */
  @Transactional(readOnly = true)
  /**
   * Grade-wise yield: for milling lots closed in the period, each output item's share of the paddy put in, by variety
   * (reversed outputs netted off). Items are the grades recorded at output (for example RICE-1121-DUBAR), or the fraction's
   * standard item.
   */
  public List<Map<String, Object>> gradeYield(UUID plantId, LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) throw new ReportRuleViolation("Choose a period: from date on or before to date");
    if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366) throw new ReportRuleViolation("Choose at most one year at a time");
    List<Map<String, Object>> rows = jdbc.sql("""
        with lots as (select id, upper(trim(variety)) as variety from production_lot where plant_id = ? and kind = 'MILLING' and status = 'CLOSED'
                      and (closed_at at time zone 'Asia/Kolkata')::date between ? and ?),
             outs as (select m.lot_id, coalesce(m.item, m.fraction) as item, m.fraction, m.kg from lot_movement m join lots l on l.id = m.lot_id where m.kind = 'OUTPUT'
                      union all
                      select o.lot_id, coalesce(o.item, o.fraction), o.fraction, -r.kg from lot_movement r join lots l on l.id = r.lot_id
                      join lot_movement o on o.tenant_id = r.tenant_id and o.id = r.reverses_id where r.kind = 'REVERSAL' and o.kind = 'OUTPUT'),
             inp as (select l.variety, sum(lo.kg) as kg, count(*) as lots from lots l join lot_output lo on lo.lot_id = l.id and lo.fraction = 'INPUT' group by l.variety)
        select i.variety, i.kg as input_kg, i.lots, o.fraction, o.item, sum(o.kg) as kg, max(im.name) as name, max(im.grade) as grade
        from outs o join lots l on l.id = o.lot_id join inp i on i.variety = l.variety
        left join item_master im on im.tenant_id = current_tenant() and im.code = o.item
        group by i.variety, i.kg, i.lots, o.fraction, o.item having sum(o.kg) > 0
        order by i.variety, array_position(array['HEAD_RICE','BROKEN','REJECTION','BRAN','HUSK','OTHER','MOISTURE_LOSS'], o.fraction), sum(o.kg) desc""")
        .params(plantId, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to)).query().listOfRows();
    Map<String, Map<String, Object>> byVariety = new java.util.LinkedHashMap<>();
    for (Map<String, Object> r : rows) {
      Map<String, Object> v = byVariety.computeIfAbsent((String) r.get("variety"), k -> {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("variety", k); m.put("lots", r.get("lots")); m.put("inputKg", r.get("input_kg")); m.put("grades", new ArrayList<Map<String, Object>>());
        return m;
      });
      BigDecimal kg = (BigDecimal) r.get("kg"), input = (BigDecimal) r.get("input_kg");
      Map<String, Object> g = new java.util.LinkedHashMap<>();
      g.put("item", r.get("item")); g.put("name", r.get("name")); g.put("grade", r.get("grade")); g.put("fraction", r.get("fraction")); g.put("kg", kg);
      g.put("pct", kg.multiply(BigDecimal.valueOf(100)).divide(input, 2, java.math.RoundingMode.HALF_UP));
      @SuppressWarnings("unchecked") List<Map<String, Object>> gs = (List<Map<String, Object>>) v.get("grades");
      gs.add(g);
    }
    return new ArrayList<>(byVariety.values());
  }

  public List<Map<String, Object>> lotMargins(UUID plantId, LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) throw new ReportRuleViolation("Choose a period: from date on or before to date");
    if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366) throw new ReportRuleViolation("Choose at most one year at a time");
    Map<String, Optional<BigDecimal>> priceCache = new HashMap<>(), costCache = new HashMap<>();
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> lot : jdbc.sql("""
        select l.id, l.lot_no, l.variety, coalesce(l.custody, false) as custody, l.closed_at,
               coalesce((select kg from lot_output o where o.lot_id = l.id and o.fraction = 'INPUT'), 0) as input_kg
        from production_lot l where l.plant_id = ? and l.kind = 'MILLING' and l.status = 'CLOSED'
          and (l.closed_at at time zone 'Asia/Kolkata')::date between ? and ? order by l.closed_at desc""")
        .params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows()) {
      Map<String, Object> row = new LinkedHashMap<>();
      String variety = (String) lot.get("variety");
      boolean custody = Boolean.TRUE.equals(lot.get("custody"));
      BigDecimal inputQtl = dec(lot.get("input_kg")).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
      row.put("lotId", lot.get("id")); row.put("lotNo", lot.get("lot_no")); row.put("variety", variety); row.put("closedAt", lot.get("closed_at"));
      row.put("custody", custody); row.put("inputQtl", inputQtl);
      if (custody) { out.add(row); continue; }
      List<LotMargin.Output> outputs = new ArrayList<>();
      for (Map<String, Object> o : jdbc.sql("select fraction, kg from lot_output where lot_id = ? and fraction not in ('INPUT','MOISTURE_LOSS') and kg > 0")
          .param(lot.get("id")).query().listOfRows()) {
        Fraction f = Fraction.valueOf((String) o.get("fraction"));
        String item = OutputItems.itemFor(f, variety, false).orElse(null);
        if (item == null) continue;
        BigDecimal qtl = dec(o.get("kg")).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
        outputs.add(new LotMargin.Output(f.name(), item, qtl, priceCache.computeIfAbsent(item, this::salePrice).orElse(null)));
      }
      BigDecimal cost = costCache.computeIfAbsent(variety == null ? "" : variety, this::paddyCost).orElse(null);
      LotMargin.Result r = LotMargin.of(inputQtl, cost, outputs);
      row.put("paddyCostPerQtl", cost); row.put("paddyCost", r.paddyCost()); row.put("outputValue", r.outputValue()); row.put("margin", r.margin());
      row.put("marginPct", r.marginPct()); row.put("marginPerQtlPaddy", r.marginPerQtlPaddy()); row.put("missingPrices", r.missingPrices());
      row.put("paddyCostKnown", r.paddyCostKnown()); row.put("complete", r.complete());
      out.add(row);
    }
    return out;
  }

  /** Average selling rate (₹/qtl, before GST) of an item over recent invoices, weighted by quantity. */
  Optional<BigDecimal> salePrice(String item) {
    return jdbc.sql("""
        select sum(dl.qty_mt * ol.rate_per_qtl) / nullif(sum(dl.qty_mt), 0) from dispatch_line dl
        join sales_order_line ol on ol.tenant_id = dl.tenant_id and ol.id = dl.order_line_id join dispatch d on d.id = dl.dispatch_id
        where dl.item = ? and d.invoice_date >= ?""").params(item, Date.valueOf(today().minusDays(PRICE_WINDOW_DAYS))).query(BigDecimal.class).optional()
        .map(v -> v.setScale(2, RoundingMode.HALF_UP));
  }

  /** Average landed cost (₹/qtl) of recent own-paddy purchases, weighted by quantity: same variety if bought, else all. */
  Optional<BigDecimal> paddyCost(String variety) {
    String sql = """
        select sum(b.landed_cost_per_qtl * b.payable_qtl) / nullif(sum(b.payable_qtl), 0) from purchase_bill b join gate_token t on t.id = b.token_id
        where b.status <> 'CANCELLED' and b.paddy_value > 0 and b.landed_cost_per_qtl > 0 and b.created_at >= ? %s""";
    Timestamp since = Timestamp.from(Instant.now(clock).minus(Duration.ofDays(PRICE_WINDOW_DAYS)));
    Optional<BigDecimal> same = variety == null || variety.isBlank() ? Optional.empty()
        : jdbc.sql(sql.formatted("and upper(t.variety) = upper(?)")).params(since, variety).query(BigDecimal.class).optional();
    return same.or(() -> jdbc.sql(sql.formatted("")).param(since).query(BigDecimal.class).optional()).map(v -> v.setScale(2, RoundingMode.HALF_UP));
  }

  // ---------------------------------------------------------------- daily summary

  @Transactional(readOnly = true)
  public DailySummary daily(UUID plantId, LocalDate day) {
    Date d = Date.valueOf(day);
    String mill = jdbc.sql("select name from tenant where id = current_tenant()").query(String.class).single();
    long trucks = jdbc.sql("select count(*) from gate_token where plant_id = ? and (opened_at at time zone 'Asia/Kolkata')::date = ?").params(plantId, d).query(Long.class).single();
    Map<String, Object> stock = jdbc.sql("""
        select coalesce(sum(qty_mt) filter (where movement = 'RECEIPT' and (item like 'PADDY%' or item like 'CUSTODY-PADDY%')), 0) as paddy_in,
               coalesce(-sum(qty_mt) filter (where movement = 'DISPATCH'), 0) as dispatched
        from stock_ledger where plant_id = ? and (occurred_at at time zone 'Asia/Kolkata')::date = ?""").params(plantId, d).query().singleRow();
    BigDecimal purchase = jdbc.sql("select coalesce(sum(paddy_value), 0) from purchase_bill where plant_id = ? and status <> 'CANCELLED' and (created_at at time zone 'Asia/Kolkata')::date = ?")
        .params(plantId, d).query(BigDecimal.class).single();
    Map<String, Object> prod = jdbc.sql("""
        select coalesce(sum(case when m.kind = 'INPUT' then m.kg when m.kind = 'REVERSAL' and r.kind = 'INPUT' then -m.kg else 0 end), 0) as milled_kg,
               coalesce(sum(case when m.kind = 'OUTPUT' and m.fraction in ('HEAD_RICE','BROKEN') then m.kg
                                 when m.kind = 'REVERSAL' and r.kind = 'OUTPUT' and r.fraction in ('HEAD_RICE','BROKEN') then -m.kg else 0 end), 0) as rice_kg
        from lot_movement m join production_lot l on l.id = m.lot_id left join lot_movement r on r.tenant_id = m.tenant_id and r.id = m.reverses_id
        where l.plant_id = ? and l.kind = 'MILLING' and (m.occurred_at at time zone 'Asia/Kolkata')::date = ?""").params(plantId, d).query().singleRow();
    BigDecimal hry = jdbc.sql("""
        select sum(h.kg) * 100 / nullif(sum(i.kg), 0) from production_lot l
        join lot_output i on i.lot_id = l.id and i.fraction = 'INPUT' left join lot_output h on h.lot_id = l.id and h.fraction = 'HEAD_RICE'
        where l.plant_id = ? and l.kind = 'MILLING' and l.status = 'CLOSED' and (l.closed_at at time zone 'Asia/Kolkata')::date = ?""").params(plantId, d).query(BigDecimal.class).optional().orElse(null);
    Map<String, Object> money = jdbc.sql("""
        select (select coalesce(sum(total), 0) from dispatch where plant_id = ? and invoice_date = ?) as invoiced,
               (select coalesce(sum(amount), 0) from receipt rc where plant_id = ? and received_on = ? and not exists (select 1 from receipt_cancellation c where c.receipt_id = rc.id)) as received,
               (select coalesce(sum(amount), 0) from receipt rc where plant_id = ? and received_on = ? and mode = 'CASH' and not exists (select 1 from receipt_cancellation c where c.receipt_id = rc.id)) as cash_in,
               (select coalesce(sum(amount), 0) from payment where plant_id = ? and status = 'PAID' and paid_on = ?) as paid,
               (select coalesce(sum(amount), 0) from payment where plant_id = ? and status = 'PAID' and paid_on = ? and mode = 'CASH') as cash_out""")
        .params(plantId, d, plantId, d, plantId, d, plantId, d, plantId, d).query().singleRow();
    return new DailySummary(day, mill, trucks, dec(stock.get("paddy_in")), purchase, dec(prod.get("milled_kg")).divide(THOUSAND, 3, RoundingMode.HALF_UP),
        dec(prod.get("rice_kg")).divide(THOUSAND, 3, RoundingMode.HALF_UP), hry == null ? null : hry.setScale(2, RoundingMode.HALF_UP), dec(stock.get("dispatched")),
        dec(money.get("invoiced")), dec(money.get("received")), dec(money.get("paid")), dec(money.get("cash_in")), dec(money.get("cash_out")), alerts(plantId));
  }
}
