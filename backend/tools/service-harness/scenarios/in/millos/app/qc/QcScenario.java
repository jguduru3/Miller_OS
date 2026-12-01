package in.millos.app.qc;

import static in.millos.app.Harness.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.audit.AuditService;
import in.millos.app.production.ProductionService;
import in.millos.app.production.ProductionService.IssueRequest;
import in.millos.app.production.ProductionService.OpenLotRequest;
import in.millos.app.qc.QcService.*;
import in.millos.domain.qc.QcRuleViolation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** QC lab through the real QcService, with the real ProductionService for the hold on the next step. */
public final class QcScenario {
  static final Auth LAB = new Auth("lab-vrm", "QC_MANAGER"), OWNER = new Auth("shalender", "OWNER"), MGR = new Auth("manager", "MILL_MANAGER"), PROD = new Auth("pragun", "PRODUCTION_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }
  static Map<String, BigDecimal> res(String len, String brk, String moist) { return Map.of("grainLengthMm", d(len), "brokenPct", d(brk), "moisturePct", d(moist)); }

  public static void run(UUID plant) {
    System.out.println("\n## QC lab (real QcService + ProductionService)");
    JdbcClient jdbc = new JdbcClient();
    QcService qc = new QcService(jdbc, new AuditService(jdbc), new ObjectMapper());
    ProductionService p = new ProductionService(jdbc, new AuditService(jdbc), new ObjectMapper());
    List<LimitBody> exportLimits = List.of(new LimitBody("grainLengthMm", d("7.5"), null, "FAIL"), new LimitBody("brokenPct", null, d("5"), "FAIL"),
        new LimitBody("brokenPct", null, d("4"), "WATCH"), new LimitBody("moisturePct", null, d("14"), "FAIL"));

    refused("a specification with min above max is refused", QcRuleViolation.class, "minimum is above maximum",
        () -> qc.createSpec(new SpecRequest("BAD", null, null, null, List.of(new LimitBody("brokenPct", d("6"), d("5"), "FAIL"))), LAB));
    UUID spec = (UUID) tx(() -> qc.createSpec(new SpecRequest("basmati-export", "Export basmati 1121", "1121", "Gulf Star", exportLimits), LAB)).get("id");
    ok("specification created (code normalised to BASMATI-EXPORT)", "BASMATI-EXPORT".equals(tx(() -> jdbc.sql("select code from qc_spec where id = ?").param(spec).query(String.class).single())));

    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "', '" + plant + "', 'Godown S', 'RICE-HEAD-1121', 'RECEIPT', 50, 'seed')");
    UUID sortex = tx(() -> p.open(new OpenLotRequest(plant, "SORTEX", "1121", null, null), PROD)).id();
    tx(() -> p.issue(sortex, new IssueRequest("Godown S", "RICE-HEAD-1121", d("20000"), null), PROD));

    refused("a sample cannot pass on what nobody measured", QcRuleViolation.class, "needs brokenPct, moisturePct",
        () -> qc.record(new TestRequest(null, sortex, null, null, "Day", Map.of("grainLengthMm", d("7.6")), null), LAB));
    TestView fail = tx(() -> qc.record(new TestRequest(null, sortex, null, "Bag 12", "Day", res("7.62", "5.6", "12.9"), null), LAB));
    ok("verdict computed FAIL from the variety's spec (" + fail.reportNo() + ")", "FAIL".equals(fail.verdict()) && fail.reportNo().startsWith("QC-U1-"));
    ok("the failed lot is HELD", "HELD".equals(fail.lotState()));

    UUID pack = tx(() -> p.open(new OpenLotRequest(plant, "PACKING", "1121", null, null), PROD)).id();
    refused("a held lot cannot feed packing (database rule)", DataIntegrityViolationException.class, "QC hold",
        () -> p.issue(pack, new IssueRequest("Godown S", "RICE-HEAD-1121", d("1000"), sortex), PROD));
    refused("no certificate for a failed, unreleased result", QcRuleViolation.class, "certificate is issued only after", () -> qc.certificate(fail.id()));
    refused("results cannot be edited", RuntimeException.class, "append-only", () -> jdbc.sql("update qc_test set verdict = 'PASS' where id = ?").param(fail.id()).update());

    refused("the lab cannot release its own failure", QcRuleViolation.class, "Only the owner or mill manager", () -> qc.release(sortex, new ReleaseRequest("Buyer accepted 5.6% broken by email"), LAB));
    refused("a concession needs a real reason", QcRuleViolation.class, "at least 10 characters", () -> qc.release(sortex, new ReleaseRequest("ok"), OWNER));
    Map<String, Object> rel = tx(() -> qc.release(sortex, new ReleaseRequest("Buyer accepted 5.6% broken by email on 28 Nov"), OWNER));
    ok("owner releases under concession", "RELEASED_UNDER_CONCESSION".equals(rel.get("state")));
    refused("the same failed test cannot be conceded twice", QcRuleViolation.class, "already released", () -> qc.release(sortex, new ReleaseRequest("Second concession for the same test"), MGR));
    tx(() -> p.issue(pack, new IssueRequest("Godown S", "RICE-HEAD-1121", d("1000"), sortex), PROD));
    ok("released lot feeds packing", true);
    ok("certificate available under concession", "Buyer accepted 5.6% broken by email on 28 Nov".equals(tx(() -> qc.certificate(fail.id())).get("concession")));

    TestView fail2 = tx(() -> qc.record(new TestRequest(null, sortex, spec, null, "Night", res("7.6", "6.1", "13"), fail.id()), LAB));
    ok("a newer failing re-test holds the lot again", "HELD".equals(fail2.lotState()));
    TestView watch = tx(() -> qc.record(new TestRequest(null, sortex, spec, null, "Night", res("7.6", "4.4", "13"), fail2.id()), LAB));
    ok("a re-test crossing only a watch limit is WATCH and releases the lot", "WATCH".equals(watch.verdict()) && "RELEASED".equals(watch.lotState()) && watch.breaches().size() == 1);
    Map<String, Object> cert = tx(() -> qc.certificate(watch.id()));
    ok("certificate carries mill, lot, spec and results", cert.get("mill") != null && "1121".equals(cert.get("variety")) && String.valueOf(cert.get("spec")).contains("BASMATI-EXPORT"));
    refused("a re-test must be for the same lot", QcRuleViolation.class, "same lot", () -> qc.record(new TestRequest(null, pack, spec, null, null, res("7.6", "3", "13"), fail.id()), LAB));

    // Changing a specification does not rewrite history.
    tx(() -> qc.updateSpec(spec, new SpecRequest("BASMATI-EXPORT", null, "1121", null, List.of(new LimitBody("brokenPct", null, d("7"), "FAIL"))), LAB));
    ok("spec version 2; the old test keeps the limits it was judged by", tx(() -> jdbc.sql("select version from qc_spec where id = ?").param(spec).query(Integer.class).single()) == 2
        && tx(() -> jdbc.sql("select spec_snapshot::text from qc_test where id = ?").param(fail.id()).query(String.class).single()).contains("grainLengthMm"));
    tx(() -> qc.setActive(spec, false, LAB));
    refused("no active specification for the variety and no DEFAULT", QcRuleViolation.class, "No active specification",
        () -> qc.record(new TestRequest(null, sortex, null, null, null, res("7.6", "3", "13"), null), LAB));
    ok("lab register lists the lot's tests", tx(() -> qc.tests(plant, sortex, null)).size() == 3 && tx(() -> qc.tests(plant, null, "FAIL")).size() >= 2);
    ok("audit chain intact after QC", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
