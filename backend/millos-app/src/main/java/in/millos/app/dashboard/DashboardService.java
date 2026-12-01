package in.millos.app.dashboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.cmr.CmrService;
import in.millos.domain.cmr.CmrRisk;
import in.millos.domain.metrics.Change;
import in.millos.domain.yield.Fraction;
import in.millos.domain.yield.MassBalance;
import in.millos.domain.yield.MassBalanceResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner command centre: the seven questions (paddy in, milled, yield, losses, stock, money, what needs attention)
 * answered for one plant and period, with the previous period for comparison. All queries run under RLS.
 */
@Service
public class DashboardService {
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  /** Indicative valuation per quintal until the rate card module lands. */
  static final Map<String, BigDecimal> VALUE_PER_QTL = Map.of("PADDY", new BigDecimal("2300"), "RICE-HEAD", new BigDecimal("3850"),
      "RICE-BROKEN", new BigDecimal("1800"), "BRAN", new BigDecimal("1600"), "HUSK", new BigDecimal("400"));
  private final JdbcClient jdbc;
  private final CmrService cmr;
  private final ObjectMapper json;

  public DashboardService(JdbcClient jdbc, CmrService cmr, ObjectMapper json) { this.jdbc = jdbc; this.cmr = cmr; this.json = json; }

  public record Kpi(String key, String label, BigDecimal value, String unit, BigDecimal changePct, BigDecimal previous,
                    BigDecimal target, String targetLabel, String goodWhen) {}
  public record GateToday(long arrived, long inYard, long rejected, long unloaded, long exited, BigDecimal receivedMt) {}
  public record Money(BigDecimal stockValue, BigDecimal payables) {}
  public record StockLine(String item, BigDecimal qtyMt, BigDecimal value) {}
  public record LotRow(String lotNo, String status, BigDecimal headRicePct, BigDecimal outturnPct, BigDecimal unaccountedPct, boolean massBalanceException) {}
  public record Attention(String severity, String title, String detail, String link) {}
  public record Summary(int periodDays, List<Kpi> kpis, GateToday gate, Money money, List<StockLine> stock, Map<String, Long> openByStage,
                        List<LotRow> lots, List<CmrService.AgreementRisk> cmr, List<Attention> attention) {}

  @Transactional(readOnly = true)
  public Summary summary(UUID plant, int days) {
    Map<String, BigDecimal> targets = targets();
    Period now = period(plant, days, 0), prev = period(plant, 2 * days, days);
    List<Kpi> kpis = List.of(
        kpi("paddyMilled", "Paddy milled", now.milled(), "MT", prev.milled(), null, null, "up"),
        kpi("headRiceYield", "Head rice yield", now.headRicePct(), "%", prev.headRicePct(), targets.get("headRiceYieldPct"), "Target", "up"),
        kpi("brokenInPack", "Broken in pack", now.brokenPct(), "%", prev.brokenPct(), targets.get("brokenSpecPct"), "Spec", "down"),
        kpi("packedRice", "Packed rice", now.packed(), "MT", prev.packed(), null, null, "up"),
        kpi("dispatchValue", "Dispatch value", now.dispatchValue(), "INR", prev.dispatchValue(), null, null, "up"),
        kpi("energyIntensity", "Energy intensity", now.kwhPerMt(), "kWh/MT", prev.kwhPerMt(), targets.get("kwhPerMt"), "Target", "down"));

    GateToday gate = jdbc.sql("""
        select count(*) filter (where opened_at >= date_trunc('day', now())) arrived,
               count(*) filter (where stage not in ('EXITED','REJECTED')) in_yard,
               count(*) filter (where stage = 'REJECTED' and opened_at >= date_trunc('day', now())) rejected,
               count(*) filter (where stage in ('TARE_WEIGHT','BILLING','GATE_PASS','EXITED') and opened_at >= date_trunc('day', now())) unloaded,
               count(*) filter (where stage = 'EXITED' and opened_at >= date_trunc('day', now())) exited
        from gate_token where plant_id = ?""").param(plant)
        .query((rs, n) -> new GateToday(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), receivedToday(plant))).single();

    List<StockLine> stock = jdbc.sql("select item, sum(qty_mt) qty from stock_balance where plant_id = ? group by item order by item").param(plant)
        .query((rs, n) -> { BigDecimal q = rs.getBigDecimal("qty"); return new StockLine(rs.getString("item"), q, value(rs.getString("item"), q)); }).list();
    BigDecimal stockValue = stock.stream().map(StockLine::value).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal payables = jdbc.sql("select coalesce(sum(net_payable),0) from purchase_bill where status = 'DUE'").query(BigDecimal.class).single();

    Map<String, Long> byStage = new LinkedHashMap<>();
    jdbc.sql("select stage, count(*) from gate_token where plant_id = ? and stage not in ('EXITED','REJECTED') group by stage").param(plant)
        .query(rs -> { byStage.put(rs.getString(1), rs.getLong(2)); });

    List<LotRow> lots = lots(plant, days);
    List<CmrService.AgreementRisk> cmrRows = cmr.controlTower();
    return new Summary(days, kpis, gate, new Money(stockValue, payables), stock, byStage, lots, cmrRows, attention(plant, lots, cmrRows));
  }

  record Period(BigDecimal milled, BigDecimal packed, BigDecimal dispatchValue, BigDecimal headRicePct, BigDecimal brokenPct, BigDecimal kwhPerMt) {}

  Period period(UUID plant, int fromDaysAgo, int toDaysAgo) {
    Map<String, Object> t = jdbc.sql("""
        select coalesce(-sum(qty_mt) filter (where movement = 'CONSUMPTION' and item like 'PADDY%'), 0) milled,
               coalesce(sum(qty_mt) filter (where movement = 'OUTPUT' and item like 'RICE-HEAD%'), 0) packed,
               coalesce(sum(-qty_mt * 10 * rate_per_qtl) filter (where movement = 'DISPATCH' and rate_per_qtl is not null), 0) dispatch_value
        from stock_ledger where plant_id = ? and occurred_at >= now() - make_interval(days => ?) and occurred_at < now() - make_interval(days => ?)""")
        .params(plant, fromDaysAgo, toDaysAgo).query().singleRow();
    BigDecimal hry = jdbc.sql("""
        select round(sum(o.kg) filter (where o.fraction = 'HEAD_RICE') * 100 / nullif(sum(o.kg) filter (where o.fraction = 'INPUT'), 0), 2)
        from lot_output o join production_lot l on l.id = o.lot_id
        where l.plant_id = ? and l.opened_at >= now() - make_interval(days => ?) and l.opened_at < now() - make_interval(days => ?)""")
        .params(plant, fromDaysAgo, toDaysAgo).query(BigDecimal.class).optional().orElse(null);
    BigDecimal broken = jdbc.sql("""
        select round(avg((q.results ->> 'brokenPct')::numeric), 2) from qc_test q join production_lot l on l.id = q.lot_id
        where l.plant_id = ? and q.tested_at >= now() - make_interval(days => ?) and q.tested_at < now() - make_interval(days => ?)""")
        .params(plant, fromDaysAgo, toDaysAgo).query(BigDecimal.class).optional().orElse(null);
    BigDecimal kwh = jdbc.sql("""
        select coalesce(sum(solar_kwh + grid_kwh + dg_kwh), 0) from energy_day
        where plant_id = ? and reading_date >= (now() - make_interval(days => ?))::date and reading_date < (now() - make_interval(days => ?))::date""")
        .params(plant, fromDaysAgo, toDaysAgo).query(BigDecimal.class).single();
    BigDecimal milled = (BigDecimal) t.get("milled");
    BigDecimal intensity = milled.signum() == 0 ? null : kwh.divide(milled, 1, RoundingMode.HALF_UP);
    return new Period(milled.setScale(1, RoundingMode.HALF_UP), ((BigDecimal) t.get("packed")).setScale(1, RoundingMode.HALF_UP),
        ((BigDecimal) t.get("dispatch_value")).setScale(0, RoundingMode.HALF_UP), hry, broken, intensity);
  }

  private BigDecimal receivedToday(UUID plant) {
    return jdbc.sql("""
        select coalesce(sum(g.kg - t.kg), 0) / 1000.0 from weighment g
        join weighment t on t.token_id = g.token_id and t.kind = 'TARE' join gate_token k on k.id = g.token_id
        where g.kind = 'GROSS' and k.plant_id = ? and t.captured_at >= date_trunc('day', now())""").param(plant).query(BigDecimal.class).single()
        .setScale(2, RoundingMode.HALF_UP);
  }

  private List<LotRow> lots(UUID plant, int days) {
    MassBalance mb = new MassBalance(new BigDecimal("0.5"));
    return jdbc.sql("""
        select l.lot_no, l.status, jsonb_object_agg(o.fraction, o.kg)::text outputs from production_lot l join lot_output o on o.lot_id = l.id
        where l.plant_id = ? and (l.status = 'OPEN' or l.closed_at >= now() - make_interval(days => ?))
        group by l.id, l.lot_no, l.status, l.opened_at order by l.opened_at desc""").params(plant, days)
        .query((rs, n) -> {
          Map<Fraction, BigDecimal> out = new EnumMap<>(Fraction.class);
          BigDecimal input = BigDecimal.ZERO;
          try {
            JsonNode o = json.readTree(rs.getString("outputs"));
            for (var it = o.fields(); it.hasNext(); ) {
              var e = it.next();
              BigDecimal kg = new BigDecimal(e.getValue().asText());
              if ("INPUT".equals(e.getKey())) input = kg; else out.put(Fraction.valueOf(e.getKey()), kg);
            }
          } catch (Exception e) { throw new IllegalStateException("Bad lot outputs for " + rs.getString("lot_no"), e); }
          if (input.signum() == 0) return new LotRow(rs.getString("lot_no"), rs.getString("status"), null, null, null, false);
          MassBalanceResult r = mb.evaluate(input, out);
          return new LotRow(rs.getString("lot_no"), rs.getString("status"), r.headRiceYieldPct(), r.totalRiceOutturnPct(), r.unaccountedPct(), r.exception());
        }).list();
  }

  private List<Attention> attention(UUID plant, List<LotRow> lots, List<CmrService.AgreementRisk> cmrRows) {
    List<Attention> a = new ArrayList<>();
    for (var c : cmrRows) if (c.position().risk() == CmrRisk.HIGH)
      a.add(new Attention("critical", "CMR deadline risk · " + c.riceType(), "Projected shortfall " + c.position().projectedShortfallMt().stripTrailingZeros().toPlainString()
          + " MT, " + c.position().daysLeft() + " days left", "/cmr"));
    for (var l : lots) if (l.massBalanceException())
      a.add(new Attention("critical", "Mass balance exception · " + l.lotNo(), l.unaccountedPct() + "% of paddy unaccounted", "/dashboard"));
    jdbc.sql("select token_no, reject_reason from gate_token where plant_id = ? and stage = 'REJECTED' and opened_at >= date_trunc('day', now())").param(plant)
        .query(rs -> { a.add(new Attention("attention", "Vehicle rejected · Token " + rs.getInt(1), rs.getString(2), "/gate")); });
    jdbc.sql("""
        select k.token_no, w.reason from weighment w join gate_token k on k.id = w.token_id
        where w.manual and k.plant_id = ? and w.captured_at >= date_trunc('day', now())""").param(plant)
        .query(rs -> { a.add(new Attention("attention", "Manual weight · Token " + rs.getInt(1), rs.getString(2), "/gate")); });
    jdbc.sql("""
        select q.report_no, q.results ->> 'brokenPct' from qc_test q join production_lot l on l.id = q.lot_id
        where l.plant_id = ? and q.verdict = 'FAIL' and q.tested_at >= now() - interval '2 days'""").param(plant)
        .query(rs -> { a.add(new Attention("attention", "QC failed · " + rs.getString(1), "Broken " + rs.getString(2) + "% above spec", "/dashboard")); });
    return a;
  }

  private Map<String, BigDecimal> targets() {
    Map<String, BigDecimal> t = new LinkedHashMap<>(Map.of("headRiceYieldPct", new BigDecimal("52"), "brokenSpecPct", new BigDecimal("5"), "kwhPerMt", new BigDecimal("50")));
    jdbc.sql("select value::text from tenant_setting where key = 'targets'").query(String.class).optional().ifPresent(raw -> {
      try { json.readTree(raw).fields().forEachRemaining(e -> t.put(e.getKey(), new BigDecimal(e.getValue().asText()))); }
      catch (Exception e) { throw new IllegalStateException("Invalid targets setting", e); }
    });
    return t;
  }

  private static BigDecimal value(String item, BigDecimal qtyMt) {
    BigDecimal rate = VALUE_PER_QTL.entrySet().stream().filter(e -> item.startsWith(e.getKey())).map(Map.Entry::getValue).findFirst().orElse(BigDecimal.ZERO);
    return qtyMt.multiply(BigDecimal.TEN).multiply(rate).setScale(0, RoundingMode.HALF_UP);
  }

  private static Kpi kpi(String key, String label, BigDecimal value, String unit, BigDecimal previous, BigDecimal target, String targetLabel, String goodWhen) {
    return new Kpi(key, label, value, unit, value == null ? null : Change.pct(value, previous), previous, target, targetLabel, goodWhen);
  }
}
