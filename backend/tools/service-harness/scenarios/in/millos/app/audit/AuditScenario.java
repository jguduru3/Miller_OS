package in.millos.app.audit;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditViewService.Query;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The audit trail read back through AuditViewService, on the entries the other scenarios wrote. */
public final class AuditScenario {
  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Audit trail (real AuditViewService)");
    JdbcClient jdbc = new JdbcClient();
    AuditViewService a = new AuditViewService(jdbc);
    // A few entries of its own, so this also runs alone (the full run adds every other scenario's entries).
    for (int i = 1; i <= 6; i++) { int n = i; tx(() -> jdbc.sql("select audit_append('lakshmi', 'accounts.receipt', ?, null, '10000', null)").param("RC-AUD-" + n).query(Long.class).single()); }
    tx(() -> jdbc.sql("select audit_append('shalender', 'admin.setting.accounts.paymentApprovalInr', 'Payments above this need approval (₹)', '100000 (default)', '150000', 'Seasonal paddy payments are larger')").query(Long.class).single());

    List<Map<String, Object>> all = (List<Map<String, Object>>) tx(() -> a.entries(new Query(null, null, null, null, null, null, null))).get("entries");
    ok("newest first, at most 100 a page (" + all.size() + ")", !all.isEmpty() && all.size() <= 100
        && ((Number) all.get(0).get("seq")).longValue() > ((Number) all.get(all.size() - 1).get("seq")).longValue());
    List<Map<String, Object>> settings = (List<Map<String, Object>>) tx(() -> a.entries(new Query(null, null, null, "admin.setting", null, null, null))).get("entries");
    ok("settings history: only setting changes, with before, after and reason", !settings.isEmpty() && settings.stream().allMatch(e -> ((String) e.get("action")).startsWith("admin.setting"))
        && settings.stream().anyMatch(e -> "150000".equals(e.get("after")) && "Seasonal paddy payments are larger".equals(e.get("reason"))));
    ok("text search finds the change by its label", ((List<?>) tx(() -> a.entries(new Query(null, null, null, null, "payments above", null, null))).get("entries")).size() >= 1);
    ok("a % typed in the search matches literally, not everything", ((List<?>) tx(() -> a.entries(new Query(null, null, null, null, "%", null, null))).get("entries")).size() < all.size());
    ok("person filter", ((List<Map<String, Object>>) tx(() -> a.entries(new Query(null, null, "shalender", null, null, null, 500))).get("entries")).stream()
        .allMatch(e -> ((String) e.get("actor")).toLowerCase().contains("shalender")));
    Map<String, Object> p1 = tx(() -> a.entries(new Query(null, null, null, null, null, null, 5)));
    Long next = ((Number) p1.get("nextBeforeSeq")).longValue();
    List<Map<String, Object>> p2 = (List<Map<String, Object>>) tx(() -> a.entries(new Query(null, null, null, null, null, next, 5))).get("entries");
    ok("pages of 5 continue below the last sequence shown", ((List<?>) p1.get("entries")).size() == 5 && p2.stream().allMatch(e -> ((Number) e.get("seq")).longValue() < next));
    Map<String, Object> v = tx(() -> a.verify());
    ok("hash chain verified over " + v.get("entries") + " entries", Boolean.TRUE.equals(v.get("verified")) && v.get("brokenAt") == null);
    ok("kinds of action listed for the filter", tx(() -> a.kinds()).stream().map(k -> k.get("kind")).toList().containsAll(List.of("admin", "accounts")));
  }
}
