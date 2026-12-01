package in.millos.app;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * Runs the real application services (not mocks) against a migrated PostgreSQL as millos_app under row-level
 * security, one transaction per service call, exactly as the API does. Spring itself is replaced by small stand-ins
 * (tools/service-harness/stubs) so this runs where Maven is unavailable. CI still runs the Spring integration tests.
 */
public final class Harness {
  public static String url, appPassword, ownerPassword;
  public static UUID tenant;
  static int pass, fail;

  public record Auth(String name, String... roles) implements Authentication {
    public String getName() { return name; }
    public Collection<? extends GrantedAuthority> getAuthorities() { return Arrays.stream(roles).map(r -> (GrantedAuthority) () -> "ROLE_" + r).toList(); }
  }

  public interface Work<T> { T run() throws Exception; }

  /** One transaction as millos_app for the current mill, like TenantAwareDataSource + @Transactional. */
  public static <T> T tx(Work<T> w) {
    try (Connection c = DriverManager.getConnection(url, "millos_app", appPassword)) {
      c.setAutoCommit(false);
      try (var st = c.createStatement()) { st.execute("select set_config('app.tenant_id', '" + tenant + "', false)"); }
      JdbcClient.bind(c);
      try { T r = w.run(); c.commit(); return r; }
      catch (Exception | Error e) { c.rollback(); throw e; }
      finally { JdbcClient.bind(null); }
    } catch (RuntimeException | Error e) { throw e; }
    catch (Exception e) { throw new RuntimeException(e); }
  }

  /** One transaction as millos_platform with no mill set, like the sign-in path (UserDirectory) before the tenant is known. */
  public static <T> T platformTx(Work<T> w) {
    try (Connection c = DriverManager.getConnection(url, "millos_platform", appPassword)) {
      c.setAutoCommit(false);
      JdbcClient.bind(c);
      try { T r = w.run(); c.commit(); return r; }
      catch (Exception | Error e) { c.rollback(); throw e; }
      finally { JdbcClient.bind(null); }
    } catch (RuntimeException | Error e) { throw e; }
    catch (Exception e) { throw new RuntimeException(e); }
  }

  /** Setup as the schema owner (creating mills and plants is a platform action). */
  public static void owner(String sql) {
    try (Connection c = DriverManager.getConnection(url, "postgres", ownerPassword); var st = c.createStatement()) { st.execute(sql); }
    catch (Exception e) { throw new RuntimeException(e); }
  }

  public static void ok(String name, boolean cond) { if (cond) { pass++; System.out.println("  PASS " + name); } else { fail++; System.out.println("  FAIL " + name); } }

  /** The call must be refused with an exception of this type whose message contains the text. */
  public static void refused(String name, Class<? extends Throwable> type, String text, Work<?> w) {
    try { tx(w); fail++; System.out.println("  FAIL " + name + " (was accepted)"); }
    catch (Throwable t) {
      String msg = String.valueOf(t.getMessage()) + (t.getCause() != null ? " / " + t.getCause().getMessage() : "");
      if (type.isInstance(t) && (text == null || msg.contains(text))) { pass++; System.out.println("  PASS " + name); }
      else { fail++; System.out.println("  FAIL " + name + " (" + t.getClass().getSimpleName() + ": " + msg + ")"); }
    }
  }

  /** A crash inside a scenario is reported as a failure and the remaining scenarios still run. */
  static void scenario(String name, Runnable r) {
    try { r.run(); }
    catch (Throwable t) { fail++; System.out.println("  FAIL " + name + " scenario stopped: " + t.getClass().getSimpleName() + ": " + t.getMessage()); }
  }

  public static void main(String[] a) throws Exception {
    url = a[0]; appPassword = a[1]; ownerPassword = a[2];
    tenant = UUID.randomUUID();
    owner("insert into tenant(id, code, name, status) values ('" + tenant + "', 'H" + tenant.toString().substring(0, 6) + "', 'Harness Mill', 'ACTIVE')");
    UUID plant = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name, capacity_mt_per_day) values ('" + plant + "', '" + tenant + "', 'U1', 'Unit 1', 120)");
    List<String> only = Arrays.asList(a).subList(3, a.length);
    if (only.isEmpty() || only.contains("gate")) scenario("gate", () -> in.millos.app.gate.GateScenario.run(plant));
    if (only.isEmpty() || only.contains("production")) scenario("production", () -> in.millos.app.production.ProductionScenario.run(plant));
    if (only.isEmpty() || only.contains("qc")) scenario("qc", () -> in.millos.app.qc.QcScenario.run(plant));
    if (only.isEmpty() || only.contains("inventory")) scenario("inventory", () -> in.millos.app.stock.InventoryScenario.run(plant));
    if (only.isEmpty() || only.contains("sales")) scenario("sales", () -> in.millos.app.sales.SalesScenario.run(plant));
    if (only.isEmpty() || only.contains("accounts")) scenario("accounts", () -> in.millos.app.accounts.AccountsScenario.run(plant));
    if (only.isEmpty() || only.contains("cmr")) scenario("cmr", () -> in.millos.app.cmr.CmrScenario.run(plant));
    if (only.isEmpty() || only.contains("maintenance")) scenario("maintenance", in.millos.app.maintenance.MaintenanceScenario::run);
    if (only.isEmpty() || only.contains("energy")) scenario("energy", in.millos.app.energy.EnergyScenario::run);
    if (only.isEmpty() || only.contains("labour")) scenario("labour", in.millos.app.labour.LabourScenario::run);
    if (only.isEmpty() || only.contains("reports")) scenario("reports", () -> in.millos.app.reports.ReportsScenario.run(plant));
    if (only.isEmpty() || only.contains("notes")) scenario("notes", in.millos.app.sales.NotesScenario::run);
    if (only.isEmpty() || only.contains("gst")) scenario("gst", in.millos.app.gst.GstScenario::run);
    if (only.isEmpty() || only.contains("admin")) scenario("admin", in.millos.app.admin.AdminScenario::run);
    if (only.isEmpty() || only.contains("ops")) scenario("ops", in.millos.app.ops.OpsScenario::run);
    if (only.isEmpty() || only.contains("web")) scenario("web", in.millos.app.web.ErrorMappingScenario::run);
    if (only.isEmpty() || only.contains("import")) scenario("import", in.millos.app.importer.ImportScenario::run);
    if (only.isEmpty() || only.contains("platform")) scenario("platform", in.millos.app.platform.PlatformScenario::run);
    if (only.isEmpty() || only.contains("plans")) scenario("plans", in.millos.app.production.PlanScenario::run);
    if (only.isEmpty() || only.contains("grades")) scenario("grades", in.millos.app.production.GradeScenario::run);
    if (only.isEmpty() || only.contains("attachments")) scenario("attachments", in.millos.app.attachments.AttachmentScenario::run);
    if (only.isEmpty() || only.contains("messaging")) scenario("messaging", () -> { try { in.millos.app.messaging.MessagingScenario.run(); } catch (Exception e) { throw new RuntimeException(e); } });
    if (only.isEmpty() || only.contains("analytics")) scenario("analytics", in.millos.app.analytics.AnalyticsScenario::run);
    if (only.isEmpty() || only.contains("ledger")) scenario("ledger", in.millos.app.ledger.LedgerScenario::run);
    if (only.isEmpty() || only.contains("audit")) scenario("audit", in.millos.app.audit.AuditScenario::run);
    System.out.println("\nService scenarios: " + (pass + fail) + "  passed: " + pass + "  failed: " + fail);
    System.exit(fail == 0 ? 0 : 1);
  }
}
