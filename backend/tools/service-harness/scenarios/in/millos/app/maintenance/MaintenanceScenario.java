package in.millos.app.maintenance;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.maintenance.MaintenanceService.*;
import in.millos.app.reports.ReportsService;
import in.millos.app.stock.InventoryService;
import in.millos.domain.maintenance.MaintenanceRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Maintenance through the real MaintenanceService on a plant of its own, and its alerts on the owner's report. */
public final class MaintenanceScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER"), MECH = new Auth("yadagiri", "MAINTENANCE"), OP = new Auth("srinu", "PRODUCTION_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Maintenance (real MaintenanceService)");
    JdbcClient jdbc = new JdbcClient();
    MaintenanceService m = new MaintenanceService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    ReportsService reports = new ReportsService(jdbc, new InventoryService(jdbc, new AuditService(jdbc), Clock.systemUTC()),
        new in.millos.app.cmr.CmrService(jdbc, new AuditService(jdbc), Clock.systemUTC()), m, new in.millos.app.energy.EnergyService(jdbc, new AuditService(jdbc), Clock.systemUTC()), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    UUID plant = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'M9', 'Maintenance unit')");
    java.util.function.Function<String, Map<String, Object>> task = title -> tx(() -> m.tasks(plant)).stream().filter(t -> title.equals(t.get("title"))).findFirst().orElseThrow();
    java.util.function.Function<String, Boolean> alert = code -> tx(() -> reports.alerts(plant)).stream().anyMatch(a -> a.code().equals(code));

    UUID husk = (UUID) tx(() -> m.createMachine(new MachineRequest(plant, "husk 9", "Husker 9", "husker", "Line 9", null), OWNER)).get("id");
    ok("machine code normalised: 'husk 9' -> HUSK-9", tx(() -> m.machines(plant)).stream().anyMatch(x -> "HUSK-9".equals(x.get("code"))));
    refused("a second HUSK-9 is refused", MaintenanceRuleViolation.class, "already exists", () -> m.createMachine(new MachineRequest(plant, "HUSK-9", "Again", "HUSKER", null, null), OWNER));
    refused("an unknown kind is refused", MaintenanceRuleViolation.class, "Unknown machine kind", () -> m.createMachine(new MachineRequest(plant, "X-1", "Toaster", "TOASTER", null, null), OWNER));
    UUID boil = (UUID) tx(() -> m.createMachine(new MachineRequest(plant, "BOIL-9", "Boiler 9", "BOILER", null, null), OWNER)).get("id");

    tx(() -> m.recordReading(husk, d("1500"), OP));
    refused("the hour meter cannot go back", MaintenanceRuleViolation.class, "cannot go back", () -> m.recordReading(husk, d("1499.5"), OP));

    tx(() -> m.addTask(husk, new TaskRequest("Change husker rubber rolls", null, 400, false), OWNER));
    refused("a task due two ways is refused", MaintenanceRuleViolation.class, "one of them", () -> m.addTask(husk, new TaskRequest("Grease", 30, 400, false), OWNER));
    ok("never-done task is overdue", "OVERDUE".equals(task.apply("Change husker rubber rolls").get("status")));
    UUID rolls = (UUID) task.apply("Change husker rubber rolls").get("id");
    refused("work by running hours needs the meter reading", MaintenanceRuleViolation.class, "hour meter reading", () -> m.complete(rolls, new DoneRequest(null, null, "rolls changed", null, null, null), MECH));
    tx(() -> m.complete(rolls, new DoneRequest(null, d("1520"), "Both rolls changed", null, null, d("18500")), MECH));
    ok("rolls done at 1520 h: next due at 1920 h, OK", d("1920").compareTo((BigDecimal) task.apply("Change husker rubber rolls").get("dueAtHours")) == 0
        && "OK".equals(task.apply("Change husker rubber rolls").get("status")));
    tx(() -> m.recordReading(husk, d("1890"), OP));
    ok("at 1890 h the rolls are due soon (last 40 h)", "DUE_SOON".equals(task.apply("Change husker rubber rolls").get("status")));

    tx(() -> m.addTask(boil, new TaskRequest("Boiler inspection (IBR)", null, null, true), OWNER));
    ok("a boiler without a recorded certificate is a statutory overdue alert", "OVERDUE".equals(task.apply("Boiler inspection (IBR)").get("status")) && alert.apply("STATUTORY_OVERDUE"));
    UUID ibr = (UUID) task.apply("Boiler inspection (IBR)").get("id");
    refused("statutory work needs its certificate", MaintenanceRuleViolation.class, "certificate number", () -> m.complete(ibr, new DoneRequest(null, null, null, null, today.plusDays(365), null), MECH));
    tx(() -> m.complete(ibr, new DoneRequest(null, null, "Inspector visit", "IBR/TS/2026/1187", today.plusDays(5), d("12000")), MECH));
    ok("certificate valid 5 more days: due soon, no longer overdue", "DUE_SOON".equals(task.apply("Boiler inspection (IBR)").get("status"))
        && alert.apply("STATUTORY_DUE_SOON") && !alert.apply("STATUTORY_OVERDUE"));

    UUID bd = (UUID) tx(() -> m.report(new BreakdownRequest(husk, "stopped", "Rolls slipping, husking poor", Instant.now().minusSeconds(3 * 3600)), OP)).get("id");
    ok("a stopped machine shows on the owner's report", alert.apply("MACHINES_STOPPED"));
    refused("one open breakdown per machine", MaintenanceRuleViolation.class, "already has an open breakdown", () -> m.report(new BreakdownRequest(husk, "DEGRADED", "Noise from bearing", null), OP));
    refused("closing needs what was done", MaintenanceRuleViolation.class, "what was done", () -> m.close(bd, new CloseRequest(null, "fixed", null, null), MECH));
    Map<String, Object> closed = tx(() -> m.close(bd, new CloseRequest(null, "Replaced both rubber rolls and set the gap", "Rolls worn early: paddy moisture high", d("4200")), MECH));
    ok("closed with about 180 minutes down", Math.abs(((Number) closed.get("downtimeMinutes")).longValue() - 180) <= 1);
    refused("a breakdown is closed once", MaintenanceRuleViolation.class, "already closed", () -> m.close(bd, new CloseRequest(null, "Replaced the rolls a second time", null, null), MECH));
    ok("machine running again: no stopped alert", !alert.apply("MACHINES_STOPPED"));

    Map<String, Object> rep = tx(() -> m.breakdowns(plant, today.minusDays(29), today));
    Map<String, Object> rel = ((List<Map<String, Object>>) rep.get("reliability")).stream().filter(x -> "HUSK-9".equals(x.get("machineCode"))).findFirst().orElseThrow();
    ok("HUSK-9 over 30 days: 1 failure, MTTR 3 h, availability below 100% (" + rel.get("availabilityPct") + "%)", ((Number) rel.get("failures")).intValue() == 1
        && Math.abs(((BigDecimal) rel.get("mttrHours")).doubleValue() - 3.0) < 0.05 && ((BigDecimal) rel.get("availabilityPct")).compareTo(d("100")) < 0);
    ok("history shows the work and the breakdown", tx(() -> m.history(husk)).size() == 2);

    refused("retiring needs a reason", MaintenanceRuleViolation.class, "reason", () -> m.retire(boil, "old", OWNER));
    tx(() -> m.retire(boil, "Replaced by the new 6 TPH boiler", OWNER));
    ok("a retired machine's tasks leave the due list", tx(() -> m.tasks(plant)).stream().noneMatch(t -> "Boiler inspection (IBR)".equals(t.get("title"))));
    ok("audit chain intact after maintenance", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
