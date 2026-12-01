package in.millos.app.analytics;

import static in.millos.app.Harness.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Trends, forecasts and performance by shift and machine (real AnalyticsService on a plant of its own). */
public final class AnalyticsScenario {
  static BigDecimal d(String s) { return new BigDecimal(s); }
  static boolean eq(Object v, String s) { return v != null && ((BigDecimal) v).compareTo(d(s)) == 0; }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Analytics (real AnalyticsService)");
    JdbcClient jdbc = new JdbcClient();
    AnalyticsService a = new AnalyticsService(jdbc);
    UUID plant = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'AN', 'Analytics unit')");
    owner("insert into stock_location(tenant_id, plant_id, code, kind, capacity_mt) values ('" + tenant + "','" + plant + "','Silo AN','SILO',500)");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "','" + plant + "','Silo AN','PADDY-1121','OPENING',10,'t'), ('"
        + tenant + "','" + plant + "','Silo AN','CUSTODY-PADDY-1121','OPENING',50,'t')");
    LocalDate y = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);
    // Shift A 07:00-11:00 on Line 1, shift B 15:00-19:00 on Line 2, shift C 23:00-03:00 (next day) on Line 1.
    String[][] lots = {{"Line 1", y + "T07:00:00+05:30", y + "T11:00:00+05:30", "10000", "6000"}, {"Line 2", y + "T15:00:00+05:30", y + "T19:00:00+05:30", "8000", "4400"},
        {"Line 1", y.minusDays(1) + "T23:00:00+05:30", y + "T03:00:00+05:30", "6000", "3480"}};
    int n = 0;
    for (String[] l : lots) {
      UUID lot = UUID.randomUUID(); n++;
      owner("insert into production_lot(id, tenant_id, plant_id, lot_no, kind, variety, machine, status, opened_at, opened_by) values ('" + lot + "','" + tenant + "','" + plant + "','AN-" + n + "-" + System.nanoTime() % 10000 + "','MILLING','1121','" + l[0] + "','OPEN','" + l[1] + "','p')");
      owner("insert into lot_movement(tenant_id, lot_id, kind, kg, location, item, actor) values ('" + tenant + "','" + lot + "','INPUT'," + l[3] + ",'Silo AN','PADDY-1121','p')");
      owner("insert into lot_movement(tenant_id, lot_id, kind, fraction, kg, actor) values ('" + tenant + "','" + lot + "','OUTPUT','HEAD_RICE'," + l[4] + ",'p')");
      owner("update production_lot set status = 'CLOSED', closed_at = '" + l[2] + "', closed_by = 'p' where id = '" + lot + "'");
    }
    Map<String, Object> perf = tx(() -> a.performance(plant, y.minusDays(1), y));
    List<Map<String, Object>> shifts = (List<Map<String, Object>>) perf.get("byShift"), machines = (List<Map<String, Object>>) perf.get("byMachine");
    java.util.function.BiFunction<List<Map<String, Object>>, String, Map<String, Object>> row = (rs, k) -> rs.stream().filter(r -> k.equals(r.get("name"))).findFirst().orElseThrow();
    ok("by shift: A 60.0% at 2.5 MT/h, B 55.0% at 2.0, C (the night lot) 58.0% at 1.5",
        eq(row.apply(shifts, "A").get("head_yield_pct"), "60.0") && eq(row.apply(shifts, "A").get("mt_per_hour"), "2.50") && eq(row.apply(shifts, "B").get("head_yield_pct"), "55.0")
        && eq(row.apply(shifts, "C").get("head_yield_pct"), "58.0") && eq(row.apply(shifts, "C").get("mt_per_hour"), "1.50"));
    ok("by machine: Line 1 two lots, 16 MT at 59.3% and 2.0 MT/h; Line 2 one lot at 55.0%",
        ((Number) row.apply(machines, "Line 1").get("lots")).intValue() == 2 && eq(row.apply(machines, "Line 1").get("input_mt"), "16.0")
        && eq(row.apply(machines, "Line 1").get("head_yield_pct"), "59.3") && eq(row.apply(machines, "Line 1").get("mt_per_hour"), "2.00") && eq(row.apply(machines, "Line 2").get("head_yield_pct"), "55.0"));
    Map<String, Object> f = tx(() -> a.forecast(plant));
    ok("stock cover: 10 MT of the mill's paddy (custody paddy left out) at 24 MT milled in 14 days = 5.8 days",
        eq(f.get("paddyStockMt"), "10") && Double.valueOf(1.7).equals(f.get("dailyMilledMt")) && Double.valueOf(5.8).equals(f.get("daysOfCover")));
    Map<String, Object> arr = (Map<String, Object>) f.get("arrivals");
    ok("no arrivals forecast without 8 weeks of history (it says why)", Boolean.FALSE.equals(arr.get("enough")) && arr.get("note").toString().contains("at least 8 weeks"));
    List<Map<String, Object>> t = tx(() -> a.trends(plant, 12));
    BigDecimal milled = t.stream().map(w -> (BigDecimal) w.get("milled_mt")).reduce(BigDecimal.ZERO, BigDecimal::add);
    ok("weekly trends: 12 weeks, the milled tonnes add up to 24 MT", t.size() == 12 && milled.compareTo(d("24.0")) == 0);
    refused("a period backwards is refused", IllegalArgumentException.class, "from on or before to", () -> a.performance(plant, y, y.minusDays(3)));
  }
}
