package in.millos.app.labour;

import in.millos.app.audit.AuditService;
import in.millos.domain.admin.SettingsCatalog;
import in.millos.domain.labour.LabourRuleViolation;
import in.millos.domain.labour.LabourRules;
import in.millos.domain.labour.LabourRules.Line;
import in.millos.domain.labour.LabourRules.Statutory;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workers and gangs, daily attendance, hamali piece work (unloading claims checked against the bags the gate recorded),
 * advances, and wage sheets: prepared for a period, approved by someone else, then paid line by line.
 */
@Service
public class LabourService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public LabourService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record WorkerRequest(UUID plantId, String code, String name, String kind, BigDecimal dailyRate, UUID gangId, boolean leader, String uan, String esiNo, String mobile) {}
  public record GangRequest(UUID plantId, String name) {}
  public record Mark(UUID workerId, String status) {}
  public record AttendanceRequest(UUID plantId, LocalDate date, List<Mark> marks) {}
  public record PieceRequest(UUID gangId, LocalDate date, String activity, Integer bags, BigDecimal ratePerBag, String overrideReason) {}
  public record AdvanceRequest(UUID workerId, BigDecimal amount, String mode, String reason) {}
  public record SheetRequest(UUID plantId, LocalDate from, LocalDate to) {}
  public record PayRequest(UUID workerId, String mode, String reference) {}

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }
  private static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

  Object setting(String key) {
    String v = jdbc.sql("select value ->> ? from tenant_setting where key = 'labour'").param(key).query(String.class).optional().orElse(null);
    SettingsCatalog.Setting s = SettingsCatalog.find("labour", key).orElseThrow();
    if (v == null) return s.defaultValue();
    return s.type() == SettingsCatalog.Type.BOOLEAN ? (Object) Boolean.parseBoolean(v) : new BigDecimal(v);
  }

  Statutory statutory() {
    return new Statutory((Boolean) setting("pfApplies"), (BigDecimal) setting("pfEmployeePct"), (BigDecimal) setting("pfEmployerPct"), (BigDecimal) setting("pfWageCeilingMonthly"),
        (Boolean) setting("esiApplies"), (BigDecimal) setting("esiEmployeePct"), (BigDecimal) setting("esiEmployerPct"), (BigDecimal) setting("esiWageLimitMonthly"),
        (BigDecimal) setting("minimumWagePerDay"));
  }

  // ---------------------------------------------------------------- workers and gangs

  @Transactional(readOnly = true)
  public Map<String, Object> roster(UUID plantId) {
    List<Map<String, Object>> gangs = jdbc.sql("select id, name, active from gang where plant_id = ? order by name").param(plantId).query().listOfRows();
    List<Map<String, Object>> workers = jdbc.sql("""
        select w.id, w.code, w.name, w.kind, w.daily_rate as "dailyRate", w.gang_id as "gangId", g.name as "gangName", w.is_leader as leader,
               w.uan, w.esi_no as "esiNo", w.mobile, w.active, coalesce(o.outstanding, 0) as "advanceOutstanding"
        from worker w left join gang g on g.id = w.gang_id left join worker_advance_outstanding o on o.worker_id = w.id
        where w.plant_id = ? order by w.active desc, g.name nulls last, w.is_leader desc, w.name""").param(plantId).query().listOfRows();
    return Map.of("gangs", gangs, "workers", workers);
  }

  @Transactional
  public Map<String, Object> addGang(GangRequest r, Authentication who) {
    if (trim(r.name()) == null) throw new LabourRuleViolation("Give the gang a name, for example the leader's");
    if (jdbc.sql("select count(*) from gang where plant_id = ? and name = ?").params(r.plantId(), r.name().trim()).query(Long.class).single() > 0)
      throw new LabourRuleViolation("There is already a gang called " + r.name().trim());
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into gang(id, tenant_id, plant_id, name, created_by) values (?, current_tenant(), ?, ?, ?)").params(id, r.plantId(), r.name().trim(), who.getName()).update();
    audit.record(who.getName(), "labour.gang.add", r.name().trim(), null, null, null);
    return Map.of("id", id);
  }

  @Transactional
  public Map<String, Object> addWorker(WorkerRequest r, Authentication who) {
    String kind = r.kind() == null ? null : r.kind().trim().toUpperCase();
    String mobile = trim(r.mobile()) == null ? null : r.mobile().replaceAll("\\D", "").replaceFirst("^91(?=\\d{10}$)", "");
    LabourRules.Worker w = new LabourRules.Worker(trim(r.name()), kind, r.dailyRate(), trim(r.uan()), trim(r.esiNo()), mobile);
    String code = trim(r.code()) == null ? null : r.code().trim().toUpperCase().replaceAll("\\s+", "-");
    if (code == null || !code.matches("[A-Z0-9][A-Z0-9-]{0,15}")) throw new LabourRuleViolation("Worker code: letters, digits and dashes, for example W-101");
    if ("HAMALI".equals(kind) && r.gangId() == null) throw new LabourRuleViolation("A hamali worker belongs to a gang");
    if (r.leader() && r.gangId() == null) throw new LabourRuleViolation("Only a gang member can lead a gang");
    if (r.gangId() != null && jdbc.sql("select count(*) from gang where id = ? and plant_id = ?").params(r.gangId(), r.plantId()).query(Long.class).single() == 0)
      throw new LabourNotFound("Gang " + r.gangId() + " not found at this plant");
    if (r.leader() && jdbc.sql("select count(*) from worker where gang_id = ? and is_leader").param(r.gangId()).query(Long.class).single() > 0)
      throw new LabourRuleViolation("This gang already has a leader");
    if (jdbc.sql("select count(*) from worker where code = ?").param(code).query(Long.class).single() > 0) throw new LabourRuleViolation("Worker " + code + " already exists");
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into worker(id, tenant_id, plant_id, code, name, kind, daily_rate, gang_id, is_leader, uan, esi_no, mobile, created_by) values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
        .params(id, r.plantId(), code, w.name(), kind, w.dailyRate(), r.gangId(), r.leader(), w.uan(), w.esiNo(), w.mobile(), who.getName()).update();
    audit.record(who.getName(), "labour.worker.add", code, null, kind + (w.dailyRate() != null ? " · ₹" + w.dailyRate().stripTrailingZeros().toPlainString() + "/day" : ""), null);
    return Map.of("id", id, "code", code);
  }

  // ---------------------------------------------------------------- attendance and piece work

  @Transactional(readOnly = true)
  public List<Map<String, Object>> attendance(UUID plantId, LocalDate date) {
    return jdbc.sql("""
        select w.id as "workerId", w.code, w.name, w.kind, g.name as "gangName", a.status, labour_period_locked(w.plant_id, ?) as locked
        from worker w left join gang g on g.id = w.gang_id left join attendance a on a.worker_id = w.id and a.work_date = ?
        where w.plant_id = ? and w.active order by g.name nulls first, w.is_leader desc, w.name""").params(Date.valueOf(date), Date.valueOf(date), plantId).query().listOfRows();
  }

  @Transactional
  public Map<String, Object> markAttendance(AttendanceRequest r, Authentication who) {
    if (r.date() == null || r.date().isAfter(today())) throw new LabourRuleViolation("Attendance cannot be marked for a future day");
    if (r.date().isBefore(today().minusDays(31))) throw new LabourRuleViolation("Attendance older than a month is not marked here; ask the owner");
    if (r.marks() == null || r.marks().isEmpty()) throw new LabourRuleViolation("Mark at least one worker");
    if (Boolean.TRUE.equals(jdbc.sql("select labour_period_locked(?, ?)").params(r.plantId(), Date.valueOf(r.date())).query(Boolean.class).single()))
      throw new LabourRuleViolation("Attendance for " + r.date() + " is in an approved wage sheet");
    int n = 0;
    for (Mark m : r.marks()) {
      LabourRules.dayWeight(m.status());
      if (jdbc.sql("select count(*) from worker where id = ? and plant_id = ? and active").params(m.workerId(), r.plantId()).query(Long.class).single() == 0)
        throw new LabourNotFound("Worker " + m.workerId() + " is not active at this plant");
      n += jdbc.sql("""
          insert into attendance(tenant_id, worker_id, work_date, status, marked_by) values (current_tenant(), ?, ?, ?, ?)
          on conflict (worker_id, work_date) do update set status = excluded.status, marked_by = excluded.marked_by, marked_at = now()""")
          .params(m.workerId(), Date.valueOf(r.date()), m.status(), who.getName()).update();
    }
    audit.record(who.getName(), "labour.attendance", r.date().toString(), null, n + " marked", null);
    return Map.of("date", r.date().toString(), "marked", n);
  }

  /** Bags the gate recorded as unloaded at the plant that day (declared bags of the trucks unloaded). */
  int recordedUnloadBags(UUID plantId, LocalDate date) {
    return jdbc.sql("""
        select coalesce(sum(bags), 0) from stock_ledger where plant_id = ? and movement = 'RECEIPT' and reference like 'Token %'
          and (occurred_at at time zone 'Asia/Kolkata')::date = ?""").params(plantId, Date.valueOf(date)).query(Integer.class).single();
  }

  /**
   * Bags that left the plant that day: sales dispatch lines and CMR depot deliveries. Null when a dispatch that day has no
   * bag count (lines from before bags were recorded), since loading cannot then be checked.
   */
  Integer recordedLoadBags(UUID plantId, LocalDate date) {
    Map<String, Object> d = jdbc.sql("""
        select coalesce(sum(l.bags), 0) as bags, count(*) filter (where l.bags is null) as unknown
        from dispatch_line l join dispatch d on d.id = l.dispatch_id where d.plant_id = ? and d.invoice_date = ?""")
        .params(plantId, Date.valueOf(date)).query().singleRow();
    if (((Number) d.get("unknown")).longValue() > 0) return null;
    int cmr = jdbc.sql("select coalesce(sum(bags), 0) from cmr_ack where plant_id = ? and delivered_on = ?").params(plantId, Date.valueOf(date)).query(Integer.class).single();
    return ((Number) d.get("bags")).intValue() + cmr;
  }

  @Transactional
  public Map<String, Object> recordPieceWork(PieceRequest r, Authentication who) {
    Map<String, Object> g = jdbc.sql("select id, plant_id, name from gang where id = ? and active").param(r.gangId()).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new LabourNotFound("Gang " + r.gangId() + " not found"));
    UUID plant = (UUID) g.get("plant_id");
    if (r.date() == null || r.date().isAfter(today())) throw new LabourRuleViolation("Piece work cannot be recorded for a future day");
    String act = r.activity() == null ? null : r.activity().trim().toUpperCase();
    if (!LabourRules.ACTIVITIES.contains(act)) throw new LabourRuleViolation("Activity is UNLOAD, LOAD, STACK or OTHER");
    BigDecimal amount = LabourRules.pieceAmount(r.bags() == null ? 0 : r.bags(), r.ratePerBag());
    if (jdbc.sql("select count(*) from worker w join attendance a on a.worker_id = w.id and a.work_date = ? where w.gang_id = ? and a.status in ('P','H')")
        .params(Date.valueOf(r.date()), r.gangId()).query(Long.class).single() == 0)
      throw new LabourRuleViolation("No one in " + g.get("name") + " is marked present on " + r.date() + "; mark attendance first");
    Integer recorded = null;
    if ("LOAD".equals(act)) {
      Integer loaded = recordedLoadBags(plant, r.date());
      if (loaded != null) {
        int already = jdbc.sql("select coalesce(sum(bags), 0) from piece_work where plant_id = ? and work_date = ? and activity = 'LOAD'").params(plant, Date.valueOf(r.date())).query(Integer.class).single();
        recorded = Math.max(0, loaded - already);
        if (LabourRules.claimExceedsRecord(r.bags(), recorded) && (r.overrideReason() == null || r.overrideReason().trim().length() < 10))
          throw new LabourRuleViolation("Dispatches recorded " + recorded + " bags loaded on " + r.date() + " not yet claimed; " + r.bags()
              + " claimed. Give the reason (at least 10 characters) to record more");
      }
    }
    if ("UNLOAD".equals(act)) {
      int already = jdbc.sql("select coalesce(sum(bags), 0) from piece_work where plant_id = ? and work_date = ? and activity = 'UNLOAD'").params(plant, Date.valueOf(r.date())).query(Integer.class).single();
      recorded = Math.max(0, recordedUnloadBags(plant, r.date()) - already);
      if (LabourRules.claimExceedsRecord(r.bags(), recorded) && (r.overrideReason() == null || r.overrideReason().trim().length() < 10))
        throw new LabourRuleViolation("The gate recorded " + recorded + " bags unloaded on " + r.date() + " not yet claimed; " + r.bags()
            + " claimed. Give the reason (at least 10 characters) to record more");
    }
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into piece_work(id, tenant_id, plant_id, gang_id, work_date, activity, bags, rate_per_bag, amount, recorded_bags, override_reason, recorded_by)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, plant, r.gangId(), Date.valueOf(r.date()), act, r.bags(), r.ratePerBag(), amount, recorded, trim(r.overrideReason()), who.getName()).update();
    audit.record(who.getName(), "labour.piece", g.get("name") + " · " + r.date(), null, act + " " + r.bags() + " bags · ₹" + amount.toPlainString(), trim(r.overrideReason()));
    return Map.of("id", id, "amount", amount, "recordedBags", recorded == null ? -1 : recorded);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> pieceWork(UUID plantId, LocalDate from, LocalDate to) {
    return jdbc.sql("""
        select p.id, p.work_date as "date", g.name as "gangName", p.activity, p.bags, p.rate_per_bag as "ratePerBag", p.amount, p.recorded_bags as "recordedBags",
               p.override_reason as "overrideReason", p.recorded_by as "recordedBy"
        from piece_work p join gang g on g.id = p.gang_id where p.plant_id = ? and p.work_date between ? and ? order by p.work_date desc, g.name""")
        .params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows();
  }

  @Transactional
  public Map<String, Object> giveAdvance(AdvanceRequest r, Authentication who) {
    Map<String, Object> w = jdbc.sql("select id, code from worker where id = ? and active").param(r.workerId()).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new LabourNotFound("Worker " + r.workerId() + " not found"));
    if (r.amount() == null || r.amount().signum() <= 0) throw new LabourRuleViolation("Advance must be more than zero");
    String mode = r.mode() == null ? "CASH" : r.mode().trim().toUpperCase();
    if (!"CASH".equals(mode) && !"BANK".equals(mode)) throw new LabourRuleViolation("Advance is paid in CASH or by BANK");
    LabourRules.requireCashWithinLimit(mode, r.amount());
    if (r.reason() == null || r.reason().trim().length() < 3) throw new LabourRuleViolation("Give the reason for the advance");
    jdbc.sql("insert into worker_advance(tenant_id, worker_id, given_on, amount, mode, reason, given_by) values (current_tenant(), ?, ?, ?, ?, ?, ?)")
        .params(r.workerId(), Date.valueOf(today()), r.amount(), mode, r.reason().trim(), who.getName()).update();
    audit.record(who.getName(), "labour.advance", (String) w.get("code"), null, "₹" + r.amount().toPlainString() + " " + mode, r.reason().trim());
    return Map.of("workerId", r.workerId(), "amount", r.amount());
  }

  // ---------------------------------------------------------------- wage sheets

  /** Prepare (or prepare again) the draft sheet for a period: every worker with days or piece work, with PF, ESI and advances. */
  @Transactional
  public Map<String, Object> prepare(SheetRequest r, Authentication who) {
    if (r.from() == null || r.to() == null || r.from().isAfter(r.to())) throw new LabourRuleViolation("Choose a period: from date on or before to date");
    if (r.to().isAfter(today())) throw new LabourRuleViolation("A wage sheet cannot include days still to come");
    int periodDays = (int) (r.to().toEpochDay() - r.from().toEpochDay() + 1);
    if (periodDays > 31) throw new LabourRuleViolation("A wage period is at most 31 days");
    if (jdbc.sql("select count(*) from wage_sheet where plant_id = ? and status <> 'DRAFT' and daterange(from_date, to_date, '[]') && daterange(?, ?, '[]')")
        .params(r.plantId(), Date.valueOf(r.from()), Date.valueOf(r.to())).query(Long.class).single() > 0)
      throw new LabourRuleViolation("Part of this period is in an approved wage sheet");
    jdbc.sql("delete from wage_sheet where plant_id = ? and status = 'DRAFT' and daterange(from_date, to_date, '[]') && daterange(?, ?, '[]')")
        .params(r.plantId(), Date.valueOf(r.from()), Date.valueOf(r.to())).update();

    Map<UUID, BigDecimal> days = new HashMap<>(), piece = new HashMap<>();
    jdbc.sql("""
        select a.worker_id, sum(case a.status when 'P' then 1 when 'H' then 0.5 else 0 end) as d from attendance a join worker w on w.id = a.worker_id
        where w.plant_id = ? and a.work_date between ? and ? group by a.worker_id""").params(r.plantId(), Date.valueOf(r.from()), Date.valueOf(r.to()))
        .query().listOfRows().forEach(x -> days.put((UUID) x.get("worker_id"), (BigDecimal) x.get("d")));
    for (Map<String, Object> p : jdbc.sql("select id, gang_id, work_date, amount from piece_work where plant_id = ? and work_date between ? and ? order by work_date")
        .params(r.plantId(), Date.valueOf(r.from()), Date.valueOf(r.to())).query().listOfRows()) {
      Map<String, BigDecimal> weights = new LinkedHashMap<>();
      jdbc.sql("""
          select w.id, a.status from worker w left join attendance a on a.worker_id = w.id and a.work_date = ? where w.gang_id = ? order by w.is_leader desc, w.code""")
          .params(p.get("work_date"), p.get("gang_id")).query().listOfRows()
          .forEach(x -> weights.put(x.get("id").toString(), x.get("status") == null ? BigDecimal.ZERO : LabourRules.dayWeight((String) x.get("status"))));
      LabourRules.shares((BigDecimal) p.get("amount"), weights).forEach((wid, amt) -> piece.merge(UUID.fromString(wid), amt, BigDecimal::add));
    }
    Statutory st = statutory();
    UUID sheet = UUID.randomUUID();
    jdbc.sql("insert into wage_sheet(id, tenant_id, plant_id, from_date, to_date, prepared_by) values (?, current_tenant(), ?, ?, ?, ?)")
        .params(sheet, r.plantId(), Date.valueOf(r.from()), Date.valueOf(r.to()), who.getName()).update();
    BigDecimal gross = BigDecimal.ZERO, net = BigDecimal.ZERO, pf = BigDecimal.ZERO, esi = BigDecimal.ZERO;
    int lines = 0, below = 0;
    for (Map<String, Object> w : jdbc.sql("""
        select w.id, w.daily_rate, coalesce(o.outstanding, 0) as adv from worker w left join worker_advance_outstanding o on o.worker_id = w.id where w.plant_id = ?""")
        .param(r.plantId()).query().listOfRows()) {
      UUID wid = (UUID) w.get("id");
      BigDecimal d = days.getOrDefault(wid, BigDecimal.ZERO), pc = piece.getOrDefault(wid, BigDecimal.ZERO);
      if (d.signum() == 0 && pc.signum() == 0) continue;
      BigDecimal adv = (BigDecimal) w.get("adv");
      Line l = LabourRules.line(d, (BigDecimal) w.get("daily_rate"), pc, periodDays, st, adv.signum() > 0 ? adv : null);
      jdbc.sql("""
          insert into wage_line(sheet_id, tenant_id, worker_id, days, time_wages, piece_wages, gross, pf_employee, pf_employer, esi_employee, esi_employer,
                                advance_recovered, net, below_minimum, notes)
          values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""")
          .params(sheet, wid, l.days(), l.timeWages(), l.pieceWages(), l.gross(), l.pfEmployee(), l.pfEmployer(), l.esiEmployee(), l.esiEmployer(),
              l.advanceRecovered(), l.net(), l.belowMinimumWage(), toJson(l.notes())).update();
      gross = gross.add(l.gross()); net = net.add(l.net()); pf = pf.add(l.pfEmployee()).add(l.pfEmployer()); esi = esi.add(l.esiEmployee()).add(l.esiEmployer());
      lines++; if (l.belowMinimumWage()) below++;
    }
    jdbc.sql("update wage_sheet set gross = ?, net = ?, pf_total = ?, esi_total = ? where id = ?").params(gross, net, pf, esi, sheet).update();
    audit.record(who.getName(), "labour.sheet.prepare", r.from() + " to " + r.to(), null, lines + " workers · gross ₹" + gross.toPlainString(), null);
    return Map.of("id", sheet, "lines", lines, "gross", gross, "net", net, "belowMinimum", below);
  }

  /** Approve: someone other than the preparer; lines under the minimum wage need the approver's reason. */
  @Transactional
  public Map<String, Object> approve(UUID sheetId, String note, Authentication who) {
    Map<String, Object> s = sheet(sheetId);
    if (!"DRAFT".equals(s.get("status"))) throw new LabourRuleViolation("This wage sheet is already approved");
    LabourRules.requireApprover((String) s.get("preparedBy"), who.getName());
    long below = jdbc.sql("select count(*) from wage_line where sheet_id = ? and below_minimum").param(sheetId).query(Long.class).single();
    if (below > 0 && (note == null || note.trim().length() < 10))
      throw new LabourRuleViolation(below + (below == 1 ? " worker is" : " workers are") + " paid below the minimum wage per day; give the reason to approve (at least 10 characters)");
    jdbc.sql("update wage_sheet set status = 'APPROVED', approved_by = ?, approved_at = now(), approval_note = ? where id = ?").params(who.getName(), trim(note), sheetId).update();
    audit.record(who.getName(), "labour.sheet.approve", s.get("fromDate") + " to " + s.get("toDate"), "DRAFT", "APPROVED", trim(note));
    return Map.of("id", sheetId, "status", "APPROVED");
  }

  @Transactional
  public Map<String, Object> pay(UUID sheetId, PayRequest r, Authentication who) {
    Map<String, Object> s = sheet(sheetId);
    if ("DRAFT".equals(s.get("status"))) throw new LabourRuleViolation("Approve the wage sheet before paying it");
    Map<String, Object> l = jdbc.sql("select net, paid_mode from wage_line where sheet_id = ? and worker_id = ? for update").params(sheetId, r.workerId()).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new LabourNotFound("No line for this worker in the sheet"));
    if (l.get("paid_mode") != null) throw new LabourRuleViolation("This worker's wages are already paid");
    String mode = r.mode() == null ? null : r.mode().trim().toUpperCase();
    if (!"CASH".equals(mode) && !"BANK".equals(mode)) throw new LabourRuleViolation("Pay in CASH or by BANK");
    LabourRules.requireCashWithinLimit(mode, (BigDecimal) l.get("net"));
    if ("BANK".equals(mode) && (r.reference() == null || r.reference().trim().length() < 6)) throw new LabourRuleViolation("Give the bank reference (UTR) of the payment");
    jdbc.sql("update wage_line set paid_mode = ?, paid_reference = ?, paid_on = ?, paid_by = ? where sheet_id = ? and worker_id = ?")
        .params(mode, trim(r.reference()), Date.valueOf(today()), who.getName(), sheetId, r.workerId()).update();
    if (jdbc.sql("select count(*) from wage_line where sheet_id = ? and paid_mode is null").param(sheetId).query(Long.class).single() == 0)
      jdbc.sql("update wage_sheet set status = 'PAID' where id = ?").param(sheetId).update();
    audit.record(who.getName(), "labour.pay", s.get("fromDate") + " to " + s.get("toDate"), null, mode + " ₹" + ((BigDecimal) l.get("net")).toPlainString(), trim(r.reference()));
    return Map.of("workerId", r.workerId(), "paid", true);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> sheets(UUID plantId) {
    return jdbc.sql("""
        select id, from_date as "fromDate", to_date as "toDate", status, prepared_by as "preparedBy", approved_by as "approvedBy", gross, net, pf_total as "pfTotal", esi_total as "esiTotal",
               (select count(*) from wage_line l where l.sheet_id = s.id) as workers, (select count(*) from wage_line l where l.sheet_id = s.id and l.below_minimum) as "belowMinimum"
        from wage_sheet s where plant_id = ? order by from_date desc limit 60""").param(plantId).query().listOfRows();
  }

  @Transactional(readOnly = true)
  public Map<String, Object> sheet(UUID id) {
    Map<String, Object> s = jdbc.sql("""
        select id, plant_id as "plantId", from_date as "fromDate", to_date as "toDate", status, prepared_by as "preparedBy", approved_by as "approvedBy", approval_note as "approvalNote",
               gross, net, pf_total as "pfTotal", esi_total as "esiTotal" from wage_sheet where id = ?""").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new LabourNotFound("Wage sheet " + id + " not found"));
    Map<String, Object> out = new LinkedHashMap<>(s);
    out.put("lines", jdbc.sql("""
        select l.worker_id as "workerId", w.code, w.name, w.kind, l.days, l.time_wages as "timeWages", l.piece_wages as "pieceWages", l.gross, l.pf_employee as "pfEmployee",
               l.esi_employee as "esiEmployee", l.advance_recovered as "advanceRecovered", l.net, l.below_minimum as "belowMinimum", l.notes::text as notes,
               l.paid_mode as "paidMode", l.paid_reference as "paidReference", l.paid_on as "paidOn"
        from wage_line l join worker w on w.id = l.worker_id where l.sheet_id = ? order by w.kind, w.name""").param(id).query().listOfRows());
    return out;
  }

  private static String toJson(List<String> notes) {
    List<String> q = new ArrayList<>();
    for (String n : notes) q.add("\"" + n.replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
    return "[" + String.join(",", q) + "]";
  }

  public static class LabourNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public LabourNotFound(String message) { super(message); }
  }
}
