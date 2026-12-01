package in.millos.app.analytics;

import in.millos.domain.analytics.Forecast;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Analytics from what the mill already records: weekly trends (arrivals, milling, yield, prices, sales, energy), forecasts
 * (paddy arrivals, stock cover) and performance by shift and machine. Weeks run Monday to Sunday, India time.
 */
@Service
public class AnalyticsService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  public AnalyticsService(JdbcClient jdbc) { this.jdbc = jdbc; }

  LocalDate today() { return LocalDate.now(INDIA); }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> trends(UUID plantId, int weeks) {
    int w = Math.max(4, Math.min(104, weeks));
    LocalDate thisMonday = today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), first = thisMonday.minusWeeks(w - 1);
    return jdbc.sql("""
        with wk as (select generate_series(?::date, ?::date, interval '7 days')::date as week),
        bills as (select date_trunc('week', created_at at time zone 'Asia/Kolkata')::date as week, sum(payable_qtl) as qtl, sum(paddy_value) as value
                  from purchase_bill where plant_id = ? and status <> 'CANCELLED' group by 1),
        milled as (select date_trunc('week', l.opened_at at time zone 'Asia/Kolkata')::date as week, sum(o.kg) as kg
                   from production_lot l join lot_output o on o.lot_id = l.id and o.fraction = 'INPUT' where l.plant_id = ? and l.kind = 'MILLING' group by 1),
        yields as (select date_trunc('week', l.closed_at at time zone 'Asia/Kolkata')::date as week,
                          sum(o.kg) filter (where o.fraction = 'HEAD_RICE') as head, sum(o.kg) filter (where o.fraction = 'INPUT') as input
                   from production_lot l join lot_output o on o.lot_id = l.id where l.plant_id = ? and l.kind = 'MILLING' and l.status = 'CLOSED' group by 1),
        sales as (select date_trunc('week', invoice_date)::date as week, sum(total) as value from dispatch where plant_id = ? group by 1),
        rice as (select date_trunc('week', d.invoice_date)::date as week, sum(l.qty_mt * ol.rate_per_qtl) / nullif(sum(l.qty_mt), 0) as rate
                 from dispatch d join dispatch_line l on l.dispatch_id = d.id join sales_order_line ol on ol.id = l.order_line_id
                 where d.plant_id = ? and l.item like 'RICE%' group by 1),
        power as (select date_trunc('week', reading_date)::date as week, sum(coalesce(grid_kwh, 0) + coalesce(solar_kwh, 0) + coalesce(dg_kwh, 0)) as kwh
                  from energy_day where plant_id = ? group by 1)
        select wk.week, round(coalesce(b.qtl, 0) / 10, 1) as arrivals_mt, round(b.value / nullif(b.qtl, 0), 0) as paddy_cost_per_qtl,
               round(coalesce(m.kg, 0) / 1000, 1) as milled_mt, round(y.head * 100 / nullif(y.input, 0), 1) as head_yield_pct,
               round(coalesce(s.value, 0), 0) as dispatch_value, round(r.rate, 0) as rice_price_per_qtl,
               round(p.kwh / nullif(m.kg / 1000, 0), 1) as kwh_per_mt
        from wk left join bills b on b.week = wk.week left join milled m on m.week = wk.week left join yields y on y.week = wk.week
             left join sales s on s.week = wk.week left join rice r on r.week = wk.week left join power p on p.week = wk.week
        order by wk.week""")
        .params(Date.valueOf(first), Date.valueOf(thisMonday), plantId, plantId, plantId, plantId, plantId, plantId).query().listOfRows();
  }

  @Transactional(readOnly = true)
  public Map<String, Object> forecast(UUID plantId) {
    // Completed weeks only (this week is still filling up), back to the first week with any arrival.
    List<Map<String, Object>> t = trends(plantId, 53);
    List<Map<String, Object>> done = t.subList(0, t.size() - 1);
    int start = 0;
    while (start < done.size() && ((BigDecimal) done.get(start).get("arrivals_mt")).signum() == 0) start++;
    List<Double> arrivals = new ArrayList<>();
    for (Map<String, Object> w : done.subList(start, done.size())) arrivals.add(((BigDecimal) w.get("arrivals_mt")).doubleValue());
    Forecast.Result f = Forecast.holt(arrivals, 4, 0.4, 0.2);
    LocalDate nextMonday = today().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
    List<Map<String, Object>> points = new ArrayList<>();
    for (Forecast.Point p : f.points()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("week", nextMonday.plusWeeks(p.step() - 1).toString()); m.put("arrivals_mt", p.value()); m.put("low", p.low()); m.put("high", p.high());
      points.add(m);
    }
    BigDecimal paddy = jdbc.sql("""
        select coalesce(sum(qty_mt), 0) from stock_ledger where plant_id = ? and item like 'PADDY%'""").param(plantId).query(BigDecimal.class).single();
    BigDecimal milled14 = jdbc.sql("""
        select coalesce(sum(o.kg), 0) / 1000 from production_lot l join lot_output o on o.lot_id = l.id and o.fraction = 'INPUT'
        where l.plant_id = ? and l.kind = 'MILLING' and l.opened_at >= now() - interval '14 days'""").param(plantId).query(BigDecimal.class).single();
    double daily = milled14.doubleValue() / 14;
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("arrivals", Map.of("enough", f.enough(), "weeksOfHistory", arrivals.size(), "trendPerWeek", f.trendPerStep(), "note", f.note() == null ? "" : f.note(), "points", points));
    out.put("paddyStockMt", paddy);
    out.put("dailyMilledMt", Math.round(daily * 10) / 10.0);
    out.put("daysOfCover", Forecast.daysOfCover(paddy.doubleValue(), daily));
    return out;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> performance(UUID plantId, LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) throw new IllegalArgumentException("Choose a period: from on or before to");
    String base = """
        with lots as (select l.id, l.machine, extract(hour from l.opened_at at time zone 'Asia/Kolkata') as h,
                             extract(epoch from (l.closed_at - l.opened_at)) / 3600 as hours,
                             sum(o.kg) filter (where o.fraction = 'INPUT') as input, sum(o.kg) filter (where o.fraction = 'HEAD_RICE') as head
                      from production_lot l join lot_output o on o.lot_id = l.id
                      where l.plant_id = ? and l.kind = 'MILLING' and l.status = 'CLOSED' and (l.closed_at at time zone 'Asia/Kolkata')::date between ? and ?
                      group by l.id)
        select %s as name, count(*) as lots, round(sum(input) / 1000, 1) as input_mt, round(sum(head) * 100 / nullif(sum(input), 0), 1) as head_yield_pct,
               round(sum(input) / 1000 / nullif(sum(hours), 0), 2) as mt_per_hour
        from lots group by 1 order by 1""";
    Object[] p = {plantId, Date.valueOf(from), Date.valueOf(to)};
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("byShift", jdbc.sql(base.formatted("case when h >= 6 and h < 14 then 'A' when h >= 14 and h < 22 then 'B' else 'C' end")).params(p).query().listOfRows());
    out.put("byMachine", jdbc.sql(base.formatted("coalesce(machine, 'Not recorded')")).params(p).query().listOfRows());
    return out;
  }
}
