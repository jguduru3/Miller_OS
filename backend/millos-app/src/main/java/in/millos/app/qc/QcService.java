package in.millos.app.qc;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.audit.AuditService;
import in.millos.domain.qc.Breach;
import in.millos.domain.qc.Limit;
import in.millos.domain.qc.LotQcStatus;
import in.millos.domain.qc.QcEvaluator;
import in.millos.domain.qc.QcResult;
import in.millos.domain.qc.QcRuleViolation;
import in.millos.domain.qc.QcSpec;
import in.millos.domain.qc.Verdict;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * QC lab. Verdicts are computed from the specification (never typed), results are immutable (a correction is a
 * re-test), and a failed lot is held until a re-test passes or an approver releases it under a written concession.
 * The database enforces immutability and the hold itself (qc_test append-only, lot_movement_guard).
 */
@Service
public class QcService {
  static final Set<String> CONCESSION_ROLES = Set.of("OWNER", "MILL_MANAGER");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final ObjectMapper json;

  public QcService(JdbcClient jdbc, AuditService audit, ObjectMapper json) { this.jdbc = jdbc; this.audit = audit; this.json = json; }

  public record LimitBody(String parameter, BigDecimal min, BigDecimal max, String severity) {}
  public record SpecRequest(String code, String name, String variety, String buyer, List<LimitBody> limits) {}
  public record TestRequest(UUID plantId, UUID lotId, UUID specId, String sampleRef, String shift, Map<String, BigDecimal> results, UUID retestOfId) {}
  public record ReleaseRequest(String reason) {}
  public record TestView(UUID id, String reportNo, String verdict, List<Breach> breaches, String lotState) {}

  // ---------------------------------------------------------------- specifications

  @Transactional
  public Map<String, Object> createSpec(SpecRequest r, Authentication who) {
    QcSpec spec = spec(r);
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into qc_spec(id, tenant_id, code, name, variety, buyer, limits, created_by) values (?, current_tenant(), ?, ?, ?, ?, ?::jsonb, ?)")
        .params(id, spec.code(), r.name() == null || r.name().isBlank() ? spec.code() : r.name(), blank(r.variety()), blank(r.buyer()), limitsJson(spec), who.getName()).update();
    audit.record(who.getName(), "qc.spec.create", spec.code(), null, limitsJson(spec), null);
    return Map.of("id", id, "code", spec.code(), "version", 1);
  }

  /** Changing limits starts a new version; tests already recorded keep the snapshot they were judged against. */
  @Transactional
  public Map<String, Object> updateSpec(UUID id, SpecRequest r, Authentication who) {
    String before = jdbc.sql("select limits::text from qc_spec where id = ? for update").param(id).query(String.class).optional()
        .orElseThrow(() -> new QcNotFound("Specification " + id + " not found"));
    QcSpec spec = spec(r);
    jdbc.sql("update qc_spec set code = ?, name = coalesce(?, name), variety = ?, buyer = ?, limits = ?::jsonb, version = version + 1, updated_at = now() where id = ?")
        .params(spec.code(), blank(r.name()), blank(r.variety()), blank(r.buyer()), limitsJson(spec), id).update();
    audit.record(who.getName(), "qc.spec.update", spec.code(), before, limitsJson(spec), null);
    return Map.of("id", id, "code", spec.code());
  }

  @Transactional
  public Map<String, Object> setActive(UUID id, boolean active, Authentication who) {
    int n = jdbc.sql("update qc_spec set active = ?, updated_at = now() where id = ?").params(active, id).update();
    if (n != 1) throw new QcNotFound("Specification " + id + " not found");
    audit.record(who.getName(), active ? "qc.spec.activate" : "qc.spec.deactivate", id.toString(), null, null, null);
    return Map.of("id", id, "active", active);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> specs() {
    return jdbc.sql("""
        select id, code, name, variety, buyer, limits::text as limits, active, version, updated_at as "updatedAt"
        from qc_spec order by active desc, code""").query().listOfRows();
  }

  // ---------------------------------------------------------------- tests

  /** Records a lab result. The specification is the one chosen, else the active one for the lot's variety, else DEFAULT. */
  @Transactional
  public TestView record(TestRequest r, Authentication who) {
    UUID plantId = r.plantId();
    String variety = null;
    if (r.lotId() != null) {
      Map<String, Object> lot = jdbc.sql("select plant_id, variety from production_lot where id = ?").param(r.lotId()).query().listOfRows().stream().findFirst()
          .orElseThrow(() -> new QcNotFound("Production lot " + r.lotId() + " not found"));
      plantId = (UUID) lot.get("plant_id");
      variety = (String) lot.get("variety");
    }
    if (plantId == null) throw new QcRuleViolation("Choose the plant or the lot the sample came from");
    String plantCode = jdbc.sql("select code from plant where id = ?").param(plantId).query(String.class).optional()
        .orElseThrow(() -> new QcNotFound("Unknown plant " + r.plantId()));
    if (r.retestOfId() != null) {
      UUID retestLot = jdbc.sql("select lot_id from qc_test where id = ?").param(r.retestOfId()).query(UUID.class).optional()
          .orElseThrow(() -> new QcNotFound("Test " + r.retestOfId() + " not found"));
      if (r.lotId() != null && !r.lotId().equals(retestLot)) throw new QcRuleViolation("A re-test must be for the same lot as the test it repeats");
    }
    UUID specId = r.specId() != null ? r.specId() : defaultSpec(variety);
    QcSpec spec = load(specId);
    QcResult res = QcEvaluator.evaluate(spec, r.results());

    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('qc_report:' || current_tenant()::text, 0))").query().singleRow();
    String prefix = "QC-" + plantCode + "-";
    int next = jdbc.sql("select coalesce(max(substring(report_no from '([0-9]+)$')::int), 0) + 1 from qc_test where report_no like ?")
        .param(prefix + "%").query(Integer.class).single();
    String reportNo = prefix + String.format("%05d", next);
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into qc_test(id, tenant_id, lot_id, plant_id, spec_id, report_no, shift, results, verdict, spec_snapshot, breaches, tested_by, retest_of, sample_ref)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?::jsonb, ?, ?, ?)""")
        .params(id, r.lotId(), plantId, specId, reportNo, blank(r.shift()), write(r.results()), res.verdict().name(),
            write(Map.of("code", spec.code(), "limits", limitsList(spec))), write(breachList(res.breaches())), who.getName(), r.retestOfId(), blank(r.sampleRef()))
        .update();
    audit.record(who.getName(), "qc.test.record", reportNo, null, res.verdict().name() + (r.retestOfId() != null ? " (re-test)" : ""), null);
    String state = r.lotId() == null ? null : jdbc.sql("select qc_lot_state(?)").param(r.lotId()).query(String.class).single();
    return new TestView(id, reportNo, res.verdict().name(), res.breaches(), state);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> tests(UUID plantId, UUID lotId, String verdict) {
    return jdbc.sql("""
        select t.id, t.report_no as "reportNo", t.verdict, t.results::text as results, t.breaches::text as breaches, t.shift, t.sample_ref as "sampleRef",
               t.tested_by as "testedBy", t.tested_at as "testedAt", t.retest_of as "retestOf", l.lot_no as "lotNo", t.lot_id as "lotId",
               t.spec_snapshot ->> 'code' as "specCode", case when t.lot_id is null then null else qc_lot_state(t.lot_id) end as "lotState"
        from qc_test t left join production_lot l on l.id = t.lot_id
        where coalesce(t.plant_id, l.plant_id) = ? and (?::uuid is null or t.lot_id = ?::uuid) and (?::text is null or t.verdict = ?::text)
        order by t.tested_at desc limit 300""")
        .params(plantId, lotId, lotId, verdict, verdict).query().listOfRows();
  }

  /** Lot hold state with its latest test and any concession. */
  @Transactional(readOnly = true)
  public Map<String, Object> lotStatus(UUID lotId) {
    if (jdbc.sql("select count(*) from production_lot where id = ?").param(lotId).query(Long.class).single() == 0) throw new QcNotFound("Production lot " + lotId + " not found");
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("lotId", lotId);
    out.put("state", jdbc.sql("select qc_lot_state(?)").param(lotId).query(String.class).single());
    out.put("latest", jdbc.sql("select id, report_no as \"reportNo\", verdict, tested_by as \"testedBy\", tested_at as \"testedAt\" from qc_test where lot_id = ? order by tested_at desc, id desc limit 1")
        .param(lotId).query().listOfRows().stream().findFirst().orElse(null));
    out.put("concessions", jdbc.sql("select r.released_by as \"releasedBy\", r.reason, r.created_at as \"at\", t.report_no as \"reportNo\" from qc_release r join qc_test t on t.id = r.test_id where r.lot_id = ? order by r.id")
        .param(lotId).query().listOfRows());
    return out;
  }

  /** Owner or mill manager releases a failed lot under a written concession; the lab cannot release its own failure. */
  @Transactional
  public Map<String, Object> release(UUID lotId, ReleaseRequest r, Authentication who) {
    jdbc.sql("select id from production_lot where id = ? for update").param(lotId).query(UUID.class).optional()
        .orElseThrow(() -> new QcNotFound("Production lot " + lotId + " not found"));
    Map<String, Object> latest = jdbc.sql("select id, verdict, tested_by, report_no from qc_test where lot_id = ? order by tested_at desc, id desc limit 1")
        .param(lotId).query().listOfRows().stream().findFirst().orElseThrow(() -> new QcRuleViolation("This lot has not been tested"));
    if (jdbc.sql("select count(*) from qc_release where test_id = ?").param(latest.get("id")).query(Long.class).single() > 0)
      throw new QcRuleViolation("Test " + latest.get("report_no") + " is already released under concession");
    boolean approver = who.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).anyMatch(CONCESSION_ROLES::contains);
    LotQcStatus.requireConcession(Verdict.valueOf((String) latest.get("verdict")), approver, (String) latest.get("tested_by"), who.getName(), r == null ? null : r.reason());
    jdbc.sql("insert into qc_release(tenant_id, lot_id, test_id, released_by, reason) values (current_tenant(), ?, ?, ?, ?)")
        .params(lotId, latest.get("id"), who.getName(), r.reason().trim()).update();
    audit.record(who.getName(), "qc.lot.release", (String) latest.get("report_no"), "HELD", "RELEASED_UNDER_CONCESSION", r.reason().trim());
    return lotStatus(lotId);
  }

  /** Certificate of analysis data: only for a released result (pass, watch, or a failure released under concession). */
  @Transactional(readOnly = true)
  public Map<String, Object> certificate(UUID testId) {
    Map<String, Object> t = jdbc.sql("""
        select t.id, t.report_no as "reportNo", t.verdict, t.results::text as results, t.spec_snapshot::text as spec, t.breaches::text as breaches,
               t.tested_by as "testedBy", t.tested_at as "testedAt", t.sample_ref as "sampleRef", t.shift, l.lot_no as "lotNo", l.variety,
               p.name as "plant", te.name as "mill", te.gstin,
               (select r.reason from qc_release r where r.test_id = t.id) as concession,
               (select r.released_by from qc_release r where r.test_id = t.id) as "concessionBy"
        from qc_test t left join production_lot l on l.id = t.lot_id
             left join plant p on p.id = coalesce(t.plant_id, l.plant_id) left join tenant te on te.id = t.tenant_id
        where t.id = ?""").param(testId).query().listOfRows().stream().findFirst().orElseThrow(() -> new QcNotFound("Test " + testId + " not found"));
    if ("FAIL".equals(t.get("verdict")) && t.get("concession") == null)
      throw new QcRuleViolation("Test " + t.get("reportNo") + " failed; a certificate is issued only after a passing re-test or a concession");
    return t;
  }

  // ---------------------------------------------------------------- helpers

  private UUID defaultSpec(String variety) {
    return jdbc.sql("""
        select id from qc_spec where active and (variety = ? or code = 'DEFAULT')
        order by case when variety = ? then 0 else 1 end, updated_at desc limit 1""")
        .params(variety, variety).query(UUID.class).optional()
        .orElseThrow(() -> new QcRuleViolation("No active specification for " + (variety == null ? "this sample" : "variety " + variety) + "; choose one or create a DEFAULT specification"));
  }

  private QcSpec load(UUID specId) {
    Map<String, Object> s = jdbc.sql("select code, active from qc_spec where id = ?").param(specId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new QcNotFound("Specification " + specId + " not found"));
    if (!Boolean.TRUE.equals(s.get("active"))) throw new QcRuleViolation("Specification " + s.get("code") + " is not active");
    List<Limit> limits = new ArrayList<>();
    for (Map<String, Object> l : jdbc.sql("""
        select e ->> 'parameter' as parameter, (e ->> 'min')::numeric as min, (e ->> 'max')::numeric as max, e ->> 'severity' as severity
        from qc_spec s, jsonb_array_elements(s.limits) e where s.id = ?""").param(specId).query().listOfRows())
      limits.add(new Limit((String) l.get("parameter"), (BigDecimal) l.get("min"), (BigDecimal) l.get("max"), Verdict.valueOf((String) l.get("severity"))));
    return new QcSpec((String) s.get("code"), limits);
  }

  private static QcSpec spec(SpecRequest r) {
    if (r.limits() == null) throw new QcRuleViolation("Add at least one limit");
    List<Limit> limits = new ArrayList<>();
    for (LimitBody b : r.limits()) {
      Verdict sev;
      try { sev = Verdict.valueOf(b.severity() == null ? "" : b.severity().trim().toUpperCase()); }
      catch (IllegalArgumentException e) { throw new QcRuleViolation("Severity must be FAIL or WATCH"); }
      limits.add(new Limit(b.parameter(), b.min(), b.max(), sev));
    }
    return new QcSpec(r.code() == null ? null : r.code().trim().toUpperCase(), limits);
  }

  private static List<Map<String, Object>> limitsList(QcSpec spec) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Limit l : spec.limits()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("parameter", l.parameter());
      if (l.min() != null) m.put("min", l.min());
      if (l.max() != null) m.put("max", l.max());
      m.put("severity", l.severity().name());
      out.add(m);
    }
    return out;
  }

  private static List<Map<String, Object>> breachList(List<Breach> bs) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Breach b : bs) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("parameter", b.parameter()); m.put("value", b.value());
      if (b.min() != null) m.put("min", b.min());
      if (b.max() != null) m.put("max", b.max());
      m.put("severity", b.severity().name());
      out.add(m);
    }
    return out;
  }

  private String limitsJson(QcSpec spec) { return write(limitsList(spec)); }

  private String write(Object o) {
    try { return json.writeValueAsString(o); } catch (Exception e) { throw new IllegalStateException(e); }
  }

  private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

  public static class QcNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public QcNotFound(String message) { super(message); }
  }
}
