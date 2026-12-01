package in.millos.app.production;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.items.ItemService;
import in.millos.app.items.ItemService.ItemRequest;
import in.millos.app.items.ItemService.PresetRequest;
import in.millos.app.production.PlanService.PlanRequest;
import in.millos.domain.production.Planning;
import in.millos.domain.production.Planning.PlanRuleViolation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The item catalogue with basmati presets, and production plans against what the shift milled. */
public final class PlanScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER"), PM = new Auth("production", "PRODUCTION_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  public static void run() {
    System.out.println("\n## Item catalogue and production plans (real ItemService, PlanService)");
    JdbcClient jdbc = new JdbcClient();
    AuditService audit = new AuditService(jdbc);
    ItemService items = new ItemService(jdbc, audit);
    String v = "P" + (System.nanoTime() % 10000);

    Map<String, Object> first = tx(() -> items.applyPreset(new PresetRequest(v, "golden_sella", true), OWNER));
    ok("golden sella preset: paddy, full grain, six broken grades, bran and husk", ((Number) first.get("added")).intValue() >= 8);
    ok("Dubar is a broken grade with HSN 100640 and its length band", tx(() -> jdbc.sql("select kind || '|' || hsn || '|' || length_band from item_master where code = ?").param("RICE-" + v + "-GSELLA-DUBAR").query(String.class).single())
        .equals("BROKEN|100640|about 1/2 to 3/4 of a grain"));
    tx(() -> items.save(new ItemRequest("RICE-" + v + "-GSELLA-DUBAR", "Dubar (export packing)", "BROKEN", v, "Dubar", "2/3 grain per our buyer", "100640", true), OWNER));
    Map<String, Object> again = tx(() -> items.applyPreset(new PresetRequest(v, "GOLDEN_SELLA", true), OWNER));
    ok("applying the preset again adds nothing and keeps the mill's own edits", ((Number) again.get("added")).intValue() == 0
        && tx(() -> jdbc.sql("select name from item_master where code = ?").param("RICE-" + v + "-GSELLA-DUBAR").query(String.class).single()).equals("Dubar (export packing)"));
    refused("an item code with spaces and lower case is normalised, but symbols are refused", IllegalArgumentException.class, "Item code", () -> items.save(new ItemRequest("rice@1121", "x y", "RICE", null, null, null, null, true), OWNER));
    refused("an unknown kind is refused", IllegalArgumentException.class, "Kind is", () -> items.save(new ItemRequest("SPECIAL", "Special", "FLOUR", null, null, null, null, true), OWNER));

    // Plans: tomorrow's morning shift for this variety, then judged in the afternoon against the lots opened in the shift.
    UUID plant = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'PL', 'Planning unit')");
    LocalDate tomorrow = ZonedDateTime.now(Planning.INDIA).toLocalDate().plusDays(1);
    PlanService plans = new PlanService(jdbc, audit);
    UUID planA = (UUID) tx(() -> plans.save(new PlanRequest(null, plant, tomorrow, "a", v.toLowerCase(), d("60"), d("62"), "Line 1", null), PM)).get("id");
    refused("one plan per shift and variety", PlanRuleViolation.class, "already has a plan", () -> plans.save(new PlanRequest(null, plant, tomorrow, "A", v, d("10"), d("62"), null, null), PM));
    tx(() -> plans.save(new PlanRequest(null, plant, tomorrow, "B", v, d("40"), d("62"), null, null), PM));
    refused("a shift already over cannot be planned", PlanRuleViolation.class, "has already ended", () -> plans.save(new PlanRequest(null, plant, tomorrow.minusDays(3), "A", v, d("40"), d("62"), null, null), PM));
    // Two lots of this variety in shift A (57.6 MT in, 36.3 MT head rice), one of another variety, one after the shift.
    String[][] lots = {{v, tomorrow + "T07:00:00+05:30", "40000", "25200"}, {v, tomorrow + "T11:30:00+05:30", "17600", "11100"},
        {"OTHER", tomorrow + "T08:00:00+05:30", "30000", "18000"}, {v, tomorrow + "T14:30:00+05:30", "20000", "12000"}};
    int n = 0;
    for (String[] l : lots) {
      UUID lot = UUID.randomUUID(); n++;
      owner("insert into production_lot(id, tenant_id, plant_id, lot_no, kind, variety, status, opened_at, opened_by) values ('" + lot + "','" + tenant + "','" + plant + "','PL-" + v + "-" + n + "','MILLING','" + l[0] + "','OPEN','" + l[1] + "','production')");
      owner("insert into lot_movement(tenant_id, lot_id, kind, kg, location, item, actor) values ('" + tenant + "','" + lot + "','INPUT'," + l[2] + ",'Silo 1','PADDY-" + l[0] + "','production')");
      owner("insert into lot_movement(tenant_id, lot_id, kind, fraction, kg, actor) values ('" + tenant + "','" + lot + "','OUTPUT','HEAD_RICE'," + l[3] + ",'production')");
    }
    PlanService afternoon = new PlanService(jdbc, audit) { @Override ZonedDateTime now() { return tomorrow.atTime(15, 0).atZone(Planning.INDIA); } };
    List<Map<String, Object>> rows = tx(() -> afternoon.plans(plant, tomorrow, tomorrow));
    Map<String, Object> a = rows.stream().filter(r -> planA.equals(r.get("id"))).findFirst().orElseThrow();
    ok("shift A: 57.6 of 60 MT milled (96%, met), yield 63.0% against 62%, from the two lots in the shift only",
        "MET".equals(a.get("status")) && d("96.0").compareTo((BigDecimal) a.get("adherence_pct")) == 0 && d("63.0").compareTo((BigDecimal) a.get("yield_pct")) == 0
        && ((Number) a.get("lots")).intValue() == 2 && Boolean.FALSE.equals(a.get("yield_low")) && Boolean.FALSE.equals(a.get("editable")));
    ok("shift B is running at 15:00 with the 14:30 lot counted", rows.stream().anyMatch(r -> "B".equals(r.get("shift")) && "RUNNING".equals(r.get("status")) && ((Number) r.get("lots")).intValue() == 1));
    refused("an ended shift's plan cannot change", PlanRuleViolation.class, "has ended", () -> afternoon.save(new PlanRequest(planA, plant, tomorrow, "A", v, d("50"), d("62"), null, null), PM));
    refused("nor be removed", PlanRuleViolation.class, "has ended", () -> { afternoon.delete(planA, PM); return null; });
    PlanService nextDay = new PlanService(jdbc, audit) { @Override ZonedDateTime now() { return tomorrow.plusDays(1).atTime(9, 0).atZone(Planning.INDIA); } };
    tx(() -> plans.save(new PlanRequest(null, plant, tomorrow, "C", v, d("30"), d("62"), null, null), PM));
    ok("a planned night shift with nothing milled shows as not run", tx(() -> nextDay.plans(plant, tomorrow, tomorrow)).stream().anyMatch(r -> "C".equals(r.get("shift")) && "NOT_RUN".equals(r.get("status"))));
    ok("audit chain intact after items and plans", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
