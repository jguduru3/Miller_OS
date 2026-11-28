package in.millos.domain.sync;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Applies commands from mill devices exactly once. Replays (same idempotency key) return the original outcome.
 * Append-only events are always accepted; edits based on an older version are held as conflicts for review.
 */
public final class SyncLedger {
  private final Map<String, SyncOutcome> seen = new ConcurrentHashMap<>();

  public SyncOutcome apply(SyncCommand c, long currentVersion) {
    SyncOutcome prior = seen.get(c.idempotencyKey());
    if (prior != null) return prior.status() == SyncStatus.APPLIED ? new SyncOutcome(SyncStatus.DUPLICATE, prior.resultId()) : prior;
    SyncOutcome outcome = (c.kind() == CommandKind.EDIT && c.baseVersion() != currentVersion)
        ? new SyncOutcome(SyncStatus.CONFLICT, null)
        : new SyncOutcome(SyncStatus.APPLIED, c.aggregateId() + "@" + (currentVersion + 1));
    SyncOutcome raced = seen.putIfAbsent(c.idempotencyKey(), outcome);
    if (raced != null) return raced.status() == SyncStatus.APPLIED ? new SyncOutcome(SyncStatus.DUPLICATE, raced.resultId()) : raced;
    return outcome;
  }
}
