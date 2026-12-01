package in.millos.app.attachments;

import in.millos.app.audit.AuditService;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Attachments as the mill keeps them: the file on the capturing device, its description, key numbers and fingerprint
 * here. Anyone who can see the record sees what is attached and on which device; only that device shows the file.
 */
@Service
public class AttachmentService {
  static final Set<String> TYPES = Set.of("GATE_TOKEN", "PURCHASE_BILL", "INVOICE", "MACHINE", "CMR_ACK", "PARTY", "WORKER", "OTHER");
  static final Set<String> MIME = Set.of("image/jpeg", "image/png", "image/webp", "application/pdf");
  private final JdbcClient jdbc;
  private final AuditService audit;
  public AttachmentService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public static class AttachmentRuleViolation extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public AttachmentRuleViolation(String m) { super(m); }
  }

  public record AttachRequest(String recordType, String recordId, String title, String fileName, String mimeType, Integer sizeBytes, String sha256,
                              String docNo, LocalDate docDate, LocalDate validUntil, BigDecimal amountInr, String note, String deviceId, String deviceLabel) {}

  @Transactional(readOnly = true)
  public List<Map<String, Object>> list(String recordType, String recordId) {
    return jdbc.sql("""
        select id, record_type, record_id, title, file_name, mime_type, size_bytes, sha256, doc_no, doc_date, valid_until, amount_inr, note,
               stored_on, device_id, device_label, created_by, created_at, removed_at, removed_by, removed_reason
        from attachment where tenant_id = current_tenant() and record_type = ? and record_id = ? order by created_at""")
        .params(recordType == null ? "" : recordType.toUpperCase(Locale.ROOT), recordId).query().listOfRows();
  }

  /** Attachments whose valid-until date falls within the next days, for the owner's report (certificates, licences). */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> expiring(int days) {
    return jdbc.sql("""
        select id, record_type, record_id, title, doc_no, valid_until from attachment
        where tenant_id = current_tenant() and removed_at is null and valid_until is not null and valid_until <= current_date + ?::int order by valid_until""")
        .param(days).query().listOfRows();
  }

  @Transactional
  public Map<String, Object> attach(AttachRequest r, Authentication who) {
    String type = r.recordType() == null ? "" : r.recordType().trim().toUpperCase(Locale.ROOT);
    if (!TYPES.contains(type)) throw new AttachmentRuleViolation("Attach to a gate entry, purchase bill, invoice, machine, CMR acknowledgement, party, worker or other record");
    if (r.recordId() == null || r.recordId().isBlank()) throw new AttachmentRuleViolation("Choose the record to attach to");
    if (r.title() == null || r.title().trim().length() < 2) throw new AttachmentRuleViolation("Give the attachment a title, for example Boiler IBR certificate");
    if (r.mimeType() == null || !MIME.contains(r.mimeType())) throw new AttachmentRuleViolation("Attach a photo (JPEG, PNG, WebP) or a PDF");
    if (r.sizeBytes() == null || r.sizeBytes() <= 0 || r.sizeBytes() > 20_000_000) throw new AttachmentRuleViolation("A file is at most 20 MB");
    String sha = r.sha256() == null ? "" : r.sha256().trim().toLowerCase(Locale.ROOT);
    if (!sha.matches("[0-9a-f]{64}")) throw new AttachmentRuleViolation("The file's fingerprint (SHA-256) is missing");
    if (r.deviceId() == null || !r.deviceId().matches("[A-Za-z0-9-]{8,64}")) throw new AttachmentRuleViolation("The device that holds the file is not identified");
    if (r.validUntil() != null && r.docDate() != null && r.validUntil().isBefore(r.docDate())) throw new AttachmentRuleViolation("Valid until is before the document date");
    if (r.amountInr() != null && r.amountInr().signum() < 0) throw new AttachmentRuleViolation("The amount cannot be negative");
    if (jdbc.sql("select count(*) from attachment where tenant_id = current_tenant() and record_type = ? and record_id = ? and sha256 = ? and removed_at is null")
        .params(type, r.recordId().trim(), sha).query(Long.class).single() > 0)
      throw new AttachmentRuleViolation("This file is already attached to this record");
    UUID id = jdbc.sql("""
        insert into attachment(tenant_id, record_type, record_id, title, file_name, mime_type, size_bytes, sha256, doc_no, doc_date, valid_until, amount_inr, note,
                               device_id, device_label, created_by)
        values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
        .params(type, r.recordId().trim(), r.title().trim(), r.fileName() == null ? "file" : r.fileName().trim(), r.mimeType(), r.sizeBytes(), sha,
            blank(r.docNo()), r.docDate() == null ? null : Date.valueOf(r.docDate()), r.validUntil() == null ? null : Date.valueOf(r.validUntil()), r.amountInr(),
            blank(r.note()), r.deviceId(), blank(r.deviceLabel()), who.getName()).query(UUID.class).single();
    audit.record(who.getName(), "attachment.add", type + " " + r.recordId().trim(), null, r.title().trim() + " · " + sha.substring(0, 12), null);
    return Map.of("id", id, "sha256", sha);
  }

  @Transactional
  public void remove(UUID id, String reason, Authentication who) {
    if (reason == null || reason.trim().length() < 5) throw new AttachmentRuleViolation("Give the reason for removing it (at least 5 characters)");
    Map<String, Object> a = jdbc.sql("select record_type, record_id, title, removed_at from attachment where id = ?").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new AttachmentRuleViolation("No such attachment"));
    if (a.get("removed_at") != null) throw new AttachmentRuleViolation("This attachment was already removed");
    jdbc.sql("update attachment set removed_at = now(), removed_by = ?, removed_reason = ? where id = ?").params(who.getName(), reason.trim(), id).update();
    audit.record(who.getName(), "attachment.remove", a.get("record_type") + " " + a.get("record_id"), (String) a.get("title"), null, reason.trim());
  }

  static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
