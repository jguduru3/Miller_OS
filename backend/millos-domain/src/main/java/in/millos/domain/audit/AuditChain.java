package in.millos.domain.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * Tamper-evident, append-only audit trail per tenant: each entry's hash covers its content and the previous hash,
 * so editing or deleting any entry breaks every link after it.
 */
public final class AuditChain {
  public static final String GENESIS = "GENESIS";
  private static final Set<String> CRITICAL_MARKERS = Set.of("manual", "override", "delete", "reopen", "adjust", "cancel", "reject");
  private final String tenantId;
  private final List<AuditEntry> entries = new ArrayList<>();

  public AuditChain(String tenantId) { this.tenantId = tenantId; }

  public static boolean isCritical(String action) { return CRITICAL_MARKERS.stream().anyMatch(action::contains); }

  public AuditEntry append(String actor, String action, String reference, String before, String after, String reason, Instant at) {
    if (isCritical(action) && (reason == null || reason.isBlank())) throw new IllegalArgumentException("Action '" + action + "' needs a reason");
    String prev = entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
    long seq = entries.size() + 1L;
    AuditEntry e = new AuditEntry(seq, tenantId, actor, action, reference, before, after, reason, at, prev,
        hash(seq, tenantId, actor, action, reference, before, after, reason, at, prev));
    entries.add(e);
    return e;
  }

  public List<AuditEntry> entries() { return Collections.unmodifiableList(entries); }

  /** Index of the first entry whose hash or link does not verify, or -1 if the chain is intact. */
  public static int firstBrokenLink(List<AuditEntry> list) {
    String prev = GENESIS;
    for (int i = 0; i < list.size(); i++) {
      AuditEntry e = list.get(i);
      String expected = hash(e.sequence(), e.tenantId(), e.actor(), e.action(), e.reference(), e.before(), e.after(), e.reason(), e.at(), e.previousHash());
      if (!e.previousHash().equals(prev) || !e.hash().equals(expected)) return i;
      prev = e.hash();
    }
    return -1;
  }

  public static String hash(long seq, String tenant, String actor, String action, String ref, String before, String after, String reason, Instant at, String prev) {
    String payload = String.join("\u001f", String.valueOf(seq), tenant, actor, action, String.valueOf(ref), String.valueOf(before),
        String.valueOf(after), String.valueOf(reason), at.toString(), prev);
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }
}
