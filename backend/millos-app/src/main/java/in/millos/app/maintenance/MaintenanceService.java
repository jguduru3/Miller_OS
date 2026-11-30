package in.millos.app.maintenance;

import in.millos.app.audit.AuditService;
import in.millos.domain.maintenance.MaintenanceRuleViolation;
import in.millos.domain.maintenance.MaintenanceRules;
import in.millos.domain.maintenance.MaintenanceRules.Due;
import in.millos.domain.maintenance.MaintenanceRules.Position;
import in.millos.domain.maintenance.MaintenanceRules.Task;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Machines and their upkeep: the asset register, hour meter readings, scheduled and statutory tasks with what is due,
 * completed work, and breakdowns with downtime and reliability (MTBF, MTTR, availability).
 */
@Service
public class MaintenanceService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public MaintenanceService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record MachineRequest(UUID plantId, String code, String name, String kind, String line, LocalDate installedOn) {}
  public record TaskRequest(String title, Integer intervalDays, Integer intervalHours, boolean statutory) {}
  public record DoneRequest(LocalDate doneOn, BigDecimal meterHours, String notes, String certificateNo, LocalDate certificateValidTo, BigDecimal costInr) {}
  public record BreakdownRequest(UUID machineId, String severity, String description, Instant startedAt) {}
  public record CloseRequest(Instant endedAt, String action, String cause, BigDecimal costInr) {}

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }
  private static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

  // ---------------------------------------------------------------- machines and meters

  @Transactional(readOnly = true)
  public List<Map<String, Object>> machines(UUID plantId) {
    List<Map<String, Object>> due = tasks(plantId);
    return jdbc.sql("""
        select m.id, m.code, m.name, m.kind, m.line, m.installed_on as "installedOn", m.status,
               (select hours from machine_reading r where r.machine_id = m.id order by r.id desc limit 1) as "meterHours",
               (select read_at from machine_reading r where r.machine_id = m.id order by r.id desc limit 1) as "meterReadAt",
               b.id as "openBreakdownId", b.severity as "openSeverity", b.started_at as "openSince", b.description as "openDescription"
        from machine m left join breakdown b on b.machine_id = m.id and b.ended_at is null
        where m.plant_id = ? order by m.status, m.line nulls last, m.code""").param(plantId).query().listOfRows().stream().map(r -> {
          Map<String, Object> m = new LinkedHashMap<>(r);
          List<Map<String, Object>> mine = due.stream().filter(t -> r.get("id").equals(t.get("machineId"))).toList();
          m.put("overdue", mine.stream().filter(t -> "OVERDUE".equals(t.get("status"))).count());
          m.put("dueSoon", mine.stream().filter(t -> "DUE_SOON".equals(t.get("status"))).count());
          return m;
        }).toList();
  }

  @Transactional
  public Map<String, Object> createMachine(MachineRequest r, Authentication who) {
    String code = trim(r.code()) == null ? null : r.code().trim().toUpperCase().replaceAll("\\s+", "-");
    if (code == null || !code.matches("[A-Z0-9][A-Z0-9-]{0,23}")) throw new MaintenanceRuleViolation("Machine code: letters, digits and dashes, for example HUSK-1");
    if (trim(r.name()) == null) throw new MaintenanceRuleViolation("Give the machine a name");
    String kind = r.kind() == null ? null : r.kind().trim().toUpperCase();
    if (!MaintenanceRules.KINDS.contains(kind)) throw new MaintenanceRuleViolation("Unknown machine kind " + r.kind());
    if (r.installedOn() != null && r.installedOn().isAfter(today())) throw new MaintenanceRuleViolation("Installation date cannot be in the future");
    if (jdbc.sql("select count(*) from plant where id = ?").param(r.plantId()).query(Long.class).single() == 0) throw new MaintenanceNotFound("Plant " + r.plantId() + " not found");
    if (jdbc.sql("select count(*) from machine where code = ?").param(code).query(Long.class).single() > 0) throw new MaintenanceRuleViolation("Machine " + code + " already exists");
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into machine(id, tenant_id, plant_id, code, name, kind, line, installed_on, created_by) values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?)")
        .params(id, r.plantId(), code, r.name().trim(), kind, trim(r.line()), r.installedOn() == null ? null : Date.valueOf(r.installedOn()), who.getName()).update();
    audit.record(who.getName(), "maintenance.machine.create", code, null, kind + " · " + r.name().trim(), null);
    return Map.of("id", id, "code", code);
  }

  @Transactional
  public Map<String, Object> retire(UUID machineId, String reason, Authentication who) {
    Map<String, Object> m = machine(machineId);
    if (!"ACTIVE".equals(m.get("status"))) throw new MaintenanceRuleViolation("Machine " + m.get("code") + " is already retired");
    if (reason == null || reason.trim().length() < 10) throw new MaintenanceRuleViolation("Give the reason for retiring the machine (at least 10 characters)");
    if (jdbc.sql("select count(*) from breakdown where machine_id = ? and ended_at is null").param(machineId).query(Long.class).single() > 0)
      throw new MaintenanceRuleViolation("Close the open breakdown first");
    jdbc.sql("update machine set status = 'RETIRED' where id = ?").param(machineId).update();
    jdbc.sql("update maintenance_task set active = false where machine_id = ?").param(machineId).update();
    audit.record(who.getName(), "maintenance.machine.retire", (String) m.get("code"), "ACTIVE", "RETIRED", reason.trim());
    return Map.of("id", machineId, "status", "RETIRED");
  }

  @Transactional
  public Map<String, Object> recordReading(UUID machineId, BigDecimal hours, Authentication who) {
    Map<String, Object> m = machine(machineId);
    if (!"ACTIVE".equals(m.get("status"))) throw new MaintenanceRuleViolation("Machine " + m.get("code") + " is retired");
    BigDecimal prev = jdbc.sql("select hours from machine_reading where machine_id = ? order by id desc limit 1 for update").param(machineId).query(BigDecimal.class).optional().orElse(null);
    MaintenanceRules.requireMeterForward(prev, hours);
    jdbc.sql("insert into machine_reading(tenant_id, machine_id, hours, read_by) values (current_tenant(), ?, ?, ?)").params(machineId, hours, who.getName()).update();
    return Map.of("machineId", machineId, "hours", hours);
  }

  private Map<String, Object> machine(UUID id) {
    return jdbc.sql("select id, code, status from machine where id = ? for update").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new MaintenanceNotFound("Machine " + id + " not found"));
  }

  // ---------------------------------------------------------------- tasks

  @Transactional
  public Map<String, Object> addTask(UUID machineId, TaskRequest r, Authentication who) {
    Map<String, Object> m = machine(machineId);
    if (!"ACTIVE".equals(m.get("status"))) throw new MaintenanceRuleViolation("Machine " + m.get("code") + " is retired");
    Task t = new Task(trim(r.title()), r.intervalDays(), r.intervalHours(), r.statutory());
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into maintenance_task(id, tenant_id, machine_id, title, interval_days, interval_hours, statutory, created_by) values (?, current_tenant(), ?, ?, ?, ?, ?, ?)")
        .params(id, machineId, t.title(), t.intervalDays(), t.intervalHours(), t.statutory(), who.getName()).update();
    audit.record(who.getName(), "maintenance.task.create", m.get("code") + " · " + t.title(), null,
        t.statutory() ? "statutory (certificate)" : t.intervalDays() != null ? "every " + t.intervalDays() + " days" : "every " + t.intervalHours() + " h", null);
    return Map.of("id", id);
  }

  /** Every active task at the plant with when it is next due, overdue first. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> tasks(UUID plantId) {
    LocalDate today = today();
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> r : jdbc.sql("""
        select t.id, t.machine_id, m.code, m.name, t.title, t.interval_days, t.interval_hours, t.statutory,
               d.done_on, d.meter_hours, d.certificate_no, d.certificate_valid_to, d.done_by,
               (select hours from machine_reading x where x.machine_id = m.id order by x.id desc limit 1) as current_hours
        from maintenance_task t join machine m on m.id = t.machine_id
        left join lateral (select * from maintenance_done z where z.task_id = t.id order by z.id desc limit 1) d on true
        where m.plant_id = ? and t.active and m.status = 'ACTIVE'""").param(plantId).query().listOfRows()) {
      Task t = new Task((String) r.get("title"), (Integer) r.get("interval_days"), (Integer) r.get("interval_hours"), Boolean.TRUE.equals(r.get("statutory")));
      Position p = MaintenanceRules.position(t, r.get("done_on") == null ? null : ((Date) r.get("done_on")).toLocalDate(), (BigDecimal) r.get("meter_hours"),
          r.get("certificate_valid_to") == null ? null : ((Date) r.get("certificate_valid_to")).toLocalDate(), (BigDecimal) r.get("current_hours"), today);
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", r.get("id")); m.put("machineId", r.get("machine_id")); m.put("machineCode", r.get("code")); m.put("machineName", r.get("name"));
      m.put("title", t.title()); m.put("intervalDays", t.intervalDays()); m.put("intervalHours", t.intervalHours()); m.put("statutory", t.statutory());
      m.put("lastDoneOn", r.get("done_on")); m.put("lastDoneBy", r.get("done_by")); m.put("certificateNo", r.get("certificate_no"));
      m.put("dueOn", p.dueOn()); m.put("dueAtHours", p.dueAtHours()); m.put("meterHours", r.get("current_hours")); m.put("status", p.status().name());
      out.add(m);
    }
    out.sort(Comparator.comparing((Map<String, Object> m) -> Due.valueOf((String) m.get("status")) == Due.OVERDUE ? 0 : Due.valueOf((String) m.get("status")) == Due.DUE_SOON ? 1 : 2)
        .thenComparing(m -> !Boolean.TRUE.equals(m.get("statutory"))).thenComparing(m -> (String) m.get("machineCode")));
    return out;
  }

  @Transactional
  public Map<String, Object> complete(UUID taskId, DoneRequest r, Authentication who) {
    Map<String, Object> t = jdbc.sql("""
        select t.id, t.title, t.interval_hours, t.statutory, t.active, m.id as machine_id, m.code from maintenance_task t join machine m on m.id = t.machine_id where t.id = ? for update of t""")
        .param(taskId).query().listOfRows().stream().findFirst().orElseThrow(() -> new MaintenanceNotFound("Task " + taskId + " not found"));
    if (!Boolean.TRUE.equals(t.get("active"))) throw new MaintenanceRuleViolation("This task is no longer active");
    LocalDate on = r.doneOn() == null ? today() : r.doneOn();
    if (on.isAfter(today())) throw new MaintenanceRuleViolation("Work cannot be recorded for a future date");
    boolean statutory = Boolean.TRUE.equals(t.get("statutory"));
    MaintenanceRules.requireCertificate(statutory, r.certificateNo(), r.certificateValidTo(), on);
    if (r.costInr() != null && r.costInr().signum() < 0) throw new MaintenanceRuleViolation("Cost cannot be negative");
    BigDecimal hours = r.meterHours();
    if (t.get("interval_hours") != null && hours == null) throw new MaintenanceRuleViolation("Give the hour meter reading when the work was done");
    if (hours != null) {
      BigDecimal prev = jdbc.sql("select hours from machine_reading where machine_id = ? order by id desc limit 1").param(t.get("machine_id")).query(BigDecimal.class).optional().orElse(null);
      MaintenanceRules.requireMeterForward(prev, hours);
      if (prev == null || hours.compareTo(prev) > 0)
        jdbc.sql("insert into machine_reading(tenant_id, machine_id, hours, read_by) values (current_tenant(), ?, ?, ?)").params(t.get("machine_id"), hours, who.getName()).update();
    }
    jdbc.sql("insert into maintenance_done(tenant_id, task_id, done_on, meter_hours, notes, certificate_no, certificate_valid_to, cost_inr, done_by) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)")
        .params(taskId, Date.valueOf(on), hours, trim(r.notes()), statutory ? r.certificateNo().trim() : null, statutory ? Date.valueOf(r.certificateValidTo()) : null, r.costInr(), who.getName()).update();
    audit.record(who.getName(), "maintenance.task.done", t.get("code") + " · " + t.get("title"), null,
        statutory ? "certificate " + r.certificateNo().trim() + " valid to " + r.certificateValidTo() : on.toString(), null);
    return Map.of("taskId", taskId, "doneOn", on.toString());
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> history(UUID machineId) {
    return jdbc.sql("""
        select 'WORK' as kind, d.recorded_at as at, t.title as what, d.done_by as who, d.notes as detail, d.certificate_no as "certificateNo", d.cost_inr as "costInr", null::int as "downtimeMinutes"
        from maintenance_done d join maintenance_task t on t.id = d.task_id where t.machine_id = ?
        union all
        select 'BREAKDOWN', b.started_at, b.description, b.reported_by, coalesce(b.action, 'open'), null, b.cost_inr, b.downtime_minutes from breakdown b where b.machine_id = ?
        order by 2 desc limit 200""").params(machineId, machineId).query().listOfRows();
  }

  // ---------------------------------------------------------------- breakdowns

  @Transactional
  public Map<String, Object> report(BreakdownRequest r, Authentication who) {
    Map<String, Object> m = machine(r.machineId());
    if (!"ACTIVE".equals(m.get("status"))) throw new MaintenanceRuleViolation("Machine " + m.get("code") + " is retired");
    String sev = r.severity() == null ? null : r.severity().trim().toUpperCase();
    if (!"STOPPED".equals(sev) && !"DEGRADED".equals(sev)) throw new MaintenanceRuleViolation("Say whether the machine has STOPPED or is running DEGRADED");
    if (trim(r.description()) == null || r.description().trim().length() < 5) throw new MaintenanceRuleViolation("Describe what is wrong (at least 5 characters)");
    Instant started = r.startedAt() == null ? Instant.now(clock) : r.startedAt();
    if (started.isAfter(Instant.now(clock).plusSeconds(60))) throw new MaintenanceRuleViolation("A breakdown cannot start in the future");
    if (jdbc.sql("select count(*) from breakdown where machine_id = ? and ended_at is null").param(r.machineId()).query(Long.class).single() > 0)
      throw new MaintenanceRuleViolation(m.get("code") + " already has an open breakdown; add to that one");
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into breakdown(id, tenant_id, machine_id, severity, description, started_at, reported_by) values (?, current_tenant(), ?, ?, ?, ?, ?)")
        .params(id, r.machineId(), sev, r.description().trim(), Timestamp.from(started), who.getName()).update();
    audit.record(who.getName(), "maintenance.breakdown.report", (String) m.get("code"), null, sev + ": " + r.description().trim(), null);
    return Map.of("id", id);
  }

  @Transactional
  public Map<String, Object> close(UUID breakdownId, CloseRequest r, Authentication who) {
    Map<String, Object> b = jdbc.sql("select b.id, b.started_at, b.ended_at, m.code from breakdown b join machine m on m.id = b.machine_id where b.id = ? for update of b")
        .param(breakdownId).query().listOfRows().stream().findFirst().orElseThrow(() -> new MaintenanceNotFound("Breakdown " + breakdownId + " not found"));
    Instant ended = r.endedAt() == null ? Instant.now(clock) : r.endedAt();
    if (ended.isAfter(Instant.now(clock).plusSeconds(60))) throw new MaintenanceRuleViolation("The machine cannot be back in the future");
    if (r.costInr() != null && r.costInr().signum() < 0) throw new MaintenanceRuleViolation("Cost cannot be negative");
    long minutes = MaintenanceRules.close(b.get("ended_at") != null, ((Timestamp) b.get("started_at")).toInstant(), ended, r.action());
    jdbc.sql("update breakdown set ended_at = ?, action = ?, cause = ?, cost_inr = ?, closed_by = ?, downtime_minutes = ? where id = ?")
        .params(Timestamp.from(ended), r.action().trim(), trim(r.cause()), r.costInr(), who.getName(), (int) minutes, breakdownId).update();
    audit.record(who.getName(), "maintenance.breakdown.close", (String) b.get("code"), "open", minutes + " min down", r.action().trim());
    return Map.of("id", breakdownId, "downtimeMinutes", minutes);
  }

  /** Breakdowns that started in the period, and each machine's reliability over it (still-open breakdowns count to now). */
  @Transactional(readOnly = true)
  public Map<String, Object> breakdowns(UUID plantId, LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) throw new MaintenanceRuleViolation("Choose a period: from date on or before to date");
    if (to.toEpochDay() - from.toEpochDay() > 366) throw new MaintenanceRuleViolation("Choose at most one year at a time");
    Instant start = from.atStartOfDay(INDIA).toInstant(), end = to.plusDays(1).atStartOfDay(INDIA).toInstant(), now = Instant.now(clock);
    Instant until = end.isAfter(now) ? now : end;
    List<Map<String, Object>> list = jdbc.sql("""
        select b.id, m.code as "machineCode", m.name as "machineName", m.line, b.severity, b.description, b.started_at as "startedAt", b.ended_at as "endedAt",
               b.reported_by as "reportedBy", b.action, b.cause, b.cost_inr as "costInr", b.closed_by as "closedBy", b.downtime_minutes as "downtimeMinutes"
        from breakdown b join machine m on m.id = b.machine_id where m.plant_id = ? and b.started_at >= ? and b.started_at < ? order by b.started_at desc""")
        .params(plantId, Timestamp.from(start), Timestamp.from(end)).query().listOfRows();
    BigDecimal periodHours = BigDecimal.valueOf(Math.max(0, Duration.between(start, until).toMinutes())).divide(BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP);
    List<Map<String, Object>> reliability = new ArrayList<>();
    for (Map<String, Object> m : jdbc.sql("select id, code, name from machine where plant_id = ? and status = 'ACTIVE' order by code").param(plantId).query().listOfRows()) {
      List<Map<String, Object>> mine = jdbc.sql("""
          select started_at, coalesce(ended_at, ?) as ended_at from breakdown where machine_id = ? and severity = 'STOPPED' and started_at < ? and coalesce(ended_at, ?) > ?""")
          .params(Timestamp.from(now), m.get("id"), Timestamp.from(until), Timestamp.from(now), Timestamp.from(start)).query().listOfRows();
      long down = mine.stream().mapToLong(x -> {
        Instant s = ((Timestamp) x.get("started_at")).toInstant(), e = ((Timestamp) x.get("ended_at")).toInstant();
        return Math.max(0, Duration.between(s.isBefore(start) ? start : s, e.isAfter(until) ? until : e).toMinutes());
      }).sum();
      MaintenanceRules.Reliability rel = MaintenanceRules.reliability(periodHours, mine.size(), down);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("machineId", m.get("id")); row.put("machineCode", m.get("code")); row.put("machineName", m.get("name"));
      row.put("failures", rel.failures()); row.put("downtimeHours", rel.downtimeHours()); row.put("mtbfHours", rel.mtbfHours());
      row.put("mttrHours", rel.mttrHours()); row.put("availabilityPct", rel.availabilityPct());
      reliability.add(row);
    }
    reliability.sort(Comparator.comparing((Map<String, Object> x) -> (BigDecimal) x.get("availabilityPct"), Comparator.nullsLast(Comparator.naturalOrder())));
    return Map.of("breakdowns", list, "reliability", reliability, "periodHours", periodHours);
  }

  public static class MaintenanceNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public MaintenanceNotFound(String message) { super(message); }
  }
}
