package in.millos.app.platform;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.branding.BrandingService;
import in.millos.app.branding.BrandingService.BrandingRequest;
import in.millos.app.platform.PlatformService.ChangeRequest;
import in.millos.app.platform.PlatformService.OnboardRequest;
import in.millos.app.security.UserDirectory;
import in.millos.domain.admin.AdminRuleViolation;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Onboarding a mill as the platform team does (millos_platform), its owner's first sign-in, and the mill's branding. */
public final class PlatformScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER");

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Platform console and branding (real PlatformService, BrandingService)");
    JdbcClient jdbc = new JdbcClient();
    PlatformService p = new PlatformService(jdbc);
    String code = "DM" + (System.nanoTime() % 100000);
    Map<String, Object> made = platformTx(() -> p.onboard(new OnboardRequest(code.toLowerCase(), "Veer Demo Mill", "36AABCV1234K1Z5", null, "control", "Miryalguda unit",
        "Pragun Jain", " Pragun@VeerMills.IN ", true), "platform@millos"));
    UUID mill = (UUID) made.get("tenantId");
    ok("demo mill onboarded on a 14-day trial (code upper-cased, state 36 from the GSTIN)", "TRIAL".equals(made.get("status")) && code.equals(made.get("code"))
        && platformTx(() -> jdbc.sql("select state_code from tenant where id = ?").param(mill).query(String.class).single()).equals("36"));
    Map<String, Object> row = platformTx(() -> p.mills()).stream().filter(m -> mill.equals(m.get("id"))).findFirst().orElseThrow();
    ok("the console lists it: demo, owner invited by email, not signed in yet, one plant", Boolean.TRUE.equals(row.get("demo")) && "pragun@veermills.in".equals(row.get("owner_email"))
        && Boolean.FALSE.equals(row.get("owner_signed_in")) && ((Number) row.get("plants")).intValue() == 1);
    ok("demo data is there: 13 parties, 574 MT opening stock, 6 machines, 2 meters, 6 workers",
        platformTx(() -> jdbc.sql("select (select count(*) from party where tenant_id = ?) || '|' || (select sum(qty_mt)::int from stock_ledger where tenant_id = ?) || '|' || (select count(*) from machine where tenant_id = ?) || '|' || (select count(*) from energy_meter where tenant_id = ?) || '|' || (select count(*) from worker where tenant_id = ?)")
            .params(mill, mill, mill, mill, mill).query(String.class).single()).equals("13|574|6|2|6"));

    // The owner's first sign-in links to the invitation and gives them the owner role.
    UserDirectory dir = new UserDirectory(jdbc);
    UserDirectory.Resolution first = platformTx(() -> dir.resolve(mill, "google-oauth2|pragun", "pragun@veermills.in", List.of()));
    ok("the owner's first sign-in (by email) is linked and gets OWNER", first.roles().equals(List.of("OWNER")));
    // The platform team keeps its role in a mill that keeps a user list, without being on that list.
    UserDirectory.Resolution team = platformTx(() -> dir.resolve(mill, "platform-team-subject", "ops@millos.in", List.of("PLATFORM_ADMIN")));
    ok("a platform admin keeps PLATFORM_ADMIN in a mill with a user list (and gets no mill role)", team.roles().equals(List.of("PLATFORM_ADMIN")));
    UserDirectory.Resolution sneaky = platformTx(() -> dir.resolve(mill, "someone-else", "x@y.in", List.of("OWNER")));
    ok("anyone else not on the list still gets no role there", sneaky.roles().isEmpty());
    ok("the console now shows the owner signed in", Boolean.TRUE.equals(platformTx(() -> p.mills()).stream().filter(m -> mill.equals(m.get("id"))).findFirst().orElseThrow().get("owner_signed_in")));

    String taken;
    try { platformTx(() -> p.onboard(new OnboardRequest(code, "Again", null, "36", "START", null, "X", "x@y.in", false), "platform@millos")); taken = "accepted"; }
    catch (AdminRuleViolation e) { taken = e.getMessage(); }
    ok("a taken mill code is refused (as the platform role)", taken.contains("is taken"));
    refused("a GSTIN of another state is refused", AdminRuleViolation.class, "belongs to state 36",
        () -> p.onboard(new OnboardRequest(code + "B", "Other", "36AABCV1234K1Z5", "29", "START", null, "X", "x@y.in", false), "platform@millos"));
    refused("an owner without an email is refused", AdminRuleViolation.class, "owner's email",
        () -> p.onboard(new OnboardRequest(code + "C", "Other", null, "36", "START", null, "X", "not-an-email", false), "platform@millos"));
    platformTx(() -> p.change(mill, new ChangeRequest("enterprise", "suspended")));
    ok("plan and status changed (suspended mills are blocked by TenantStatusFilter)", platformTx(() -> jdbc.sql("select plan_code || '|' || status from tenant where id = ?").param(mill).query(String.class).single()).equals("ENTERPRISE|SUSPENDED"));
    refused("an unknown plan is refused", AdminRuleViolation.class, "Plan is", () -> p.change(mill, new ChangeRequest("GOLD", null)));

    // Branding, in the harness mill.
    BrandingService b = new BrandingService(jdbc, new AuditService(jdbc));
    Map<String, Object> d = tx(() -> b.get());
    ok("defaults: no colour of its own, all six dashboard tiles", d.get("primaryColor") == null && ((List<String>) d.get("dashboardTiles")).size() == 6);
    Map<String, Object> s = tx(() -> b.save(new BrandingRequest("Veer Basmati", "#0F5132", List.of("dispatchValue", "headRiceYield", "paddyMilled")), OWNER));
    ok("saved: name, colour lower-cased, tiles in the chosen order", "Veer Basmati".equals(s.get("displayName")) && "#0f5132".equals(s.get("primaryColor"))
        && s.get("dashboardTiles").equals(List.of("dispatchValue", "headRiceYield", "paddyMilled")));
    refused("a colour too light for white text is refused", AdminRuleViolation.class, "hard to read", () -> b.save(new BrandingRequest(null, "#F0A43A", null), OWNER));
    ok("the change is in the audit trail", tx(() -> jdbc.sql("select count(*) from audit_log where action = 'admin.branding'").query(Long.class).single()) >= 1);
  }
}
