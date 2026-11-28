package in.millos.domain.sync;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SyncLedgerTest {
  @Test
  void replayedCommandIsAppliedOnlyOnce() {
    SyncLedger l = new SyncLedger();
    SyncOutcome a = l.apply(new SyncCommand("dev-gate-1:00042", "token-1025", CommandKind.APPEND_EVENT, 3), 3);
    SyncOutcome b = l.apply(new SyncCommand("dev-gate-1:00042", "token-1025", CommandKind.APPEND_EVENT, 3), 4);
    assertEquals(SyncStatus.APPLIED, a.status());
    assertEquals(SyncStatus.DUPLICATE, b.status());
    assertEquals(a.resultId(), b.resultId());
  }

  @Test
  void staleEditIsAConflictForReview() {
    SyncLedger l = new SyncLedger();
    assertEquals(SyncStatus.CONFLICT, l.apply(new SyncCommand("dev-office:7", "party-12", CommandKind.EDIT, 2), 5).status());
  }

  @Test
  void appendOnlyEventsAreAcceptedEvenWhenOffline() {
    SyncLedger l = new SyncLedger();
    assertEquals(SyncStatus.APPLIED, l.apply(new SyncCommand("dev-wb:9", "token-1025", CommandKind.APPEND_EVENT, 1), 5).status());
  }
}
