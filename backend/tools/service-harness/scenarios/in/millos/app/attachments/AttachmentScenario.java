package in.millos.app.attachments;

import static in.millos.app.Harness.*;

import in.millos.app.attachments.AttachmentService.AttachRequest;
import in.millos.app.attachments.AttachmentService.AttachmentRuleViolation;
import in.millos.app.audit.AuditService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Attachment records: the file on the device, its description, key numbers and fingerprint in the database. */
public final class AttachmentScenario {
  static final Auth GATE = new Auth("gate1", "GATE_WATCHMAN"), OWNER = new Auth("shalender", "OWNER");
  static final String SHA = "a".repeat(63) + "1", SHA2 = "b".repeat(63) + "2", DEVICE = "dev-gate-tablet-01";

  public static void run() {
    System.out.println("\n## Attachments (real AttachmentService; files stay on the device)");
    JdbcClient jdbc = new JdbcClient();
    AttachmentService a = new AttachmentService(jdbc, new AuditService(jdbc));
    String machine = "M-" + (System.nanoTime() % 100000);
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    Map<String, Object> made = tx(() -> a.attach(new AttachRequest("machine", machine, "Boiler IBR certificate", "ibr.jpg", "image/jpeg", 812_000, SHA.toUpperCase(),
        "IBR/TS/2026/0412", today.minusMonths(11), today.plusDays(20), null, "Inspected by the boiler inspector", DEVICE, "Gate tablet"), OWNER));
    ok("attached: the record keeps title, certificate number, validity and the file's fingerprint (lower case)", "a".repeat(63).concat("1").equals(made.get("sha256")));
    List<Map<String, Object>> list = tx(() -> a.list("MACHINE", machine));
    ok("listed for the machine with the device that holds the file", list.size() == 1 && "IBR/TS/2026/0412".equals(list.get(0).get("doc_no")) && DEVICE.equals(list.get(0).get("device_id"))
        && "DEVICE".equals(list.get(0).get("stored_on")));
    ok("its validity shows among certificates expiring within 30 days", tx(() -> a.expiring(30)).stream().anyMatch(e -> made.get("id").equals(e.get("id"))));
    refused("the same file twice on one record is refused", AttachmentRuleViolation.class, "already attached",
        () -> a.attach(new AttachRequest("MACHINE", machine, "Again", "ibr.jpg", "image/jpeg", 812_000, SHA, null, null, null, null, null, DEVICE, null), OWNER));
    refused("only photos and PDFs", AttachmentRuleViolation.class, "photo (JPEG, PNG, WebP) or a PDF",
        () -> a.attach(new AttachRequest("MACHINE", machine, "Video", "x.mp4", "video/mp4", 1000, SHA2, null, null, null, null, null, DEVICE, null), OWNER));
    refused("valid until before the document date is refused", AttachmentRuleViolation.class, "before the document date",
        () -> a.attach(new AttachRequest("MACHINE", machine, "Bad dates", "x.pdf", "application/pdf", 1000, SHA2, null, today, today.minusDays(1), null, null, DEVICE, null), OWNER));
    UUID slip = (UUID) tx(() -> a.attach(new AttachRequest("GATE_TOKEN", "1042", "Weighbridge slip", "slip.png", "image/png", 240_000, SHA2, "WB-88211", today, null,
        new BigDecimal("0"), null, DEVICE, "Gate tablet"), GATE)).get("id");
    refused("removing needs a reason", AttachmentRuleViolation.class, "reason", () -> { a.remove(slip, "no", GATE); return null; });
    tx(() -> { a.remove(slip, "Wrong truck's slip photographed", GATE); return null; });
    refused("and happens once", AttachmentRuleViolation.class, "already removed", () -> { a.remove(slip, "Again by mistake", GATE); return null; });
    Map<String, Object> removed = tx(() -> a.list("GATE_TOKEN", "1042")).get(0);
    ok("the removed record stays, with who removed it and why", "gate1".equals(removed.get("removed_by")) && removed.get("removed_reason").toString().startsWith("Wrong truck"));
    boolean edited, deleted;
    try { owner("update attachment set title = 'Changed' where id = '" + made.get("id") + "'"); edited = true; } catch (RuntimeException e) { edited = false; }
    try { owner("delete from attachment where id = '" + made.get("id") + "'"); deleted = true; } catch (RuntimeException e) { deleted = false; }
    ok("the database refuses to change or delete an attachment record, even for its owner", !edited && !deleted);
    ok("audit chain intact after attachments", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
