package in.millos.domain.audit;

import java.time.Instant;

public record AuditEntry(long sequence, String tenantId, String actor, String action, String reference, String before, String after,
                         String reason, Instant at, String previousHash, String hash) {}
