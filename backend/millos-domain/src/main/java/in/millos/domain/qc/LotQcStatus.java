package in.millos.domain.qc;

/**
 * Whether a lot may move on (into packing or dispatch). The latest test decides; a failed lot is held until a re-test
 * passes or an approver (owner or mill manager, not the lab) releases it under a written concession.
 */
public final class LotQcStatus {
  private LotQcStatus() {}

  public enum State { NOT_TESTED, RELEASED, HELD, RELEASED_UNDER_CONCESSION }

  public static State of(Verdict latest, boolean concessionAfterLatest) {
    if (latest == null) return State.NOT_TESTED;
    if (latest != Verdict.FAIL) return State.RELEASED;
    return concessionAfterLatest ? State.RELEASED_UNDER_CONCESSION : State.HELD;
  }

  /** A concession is a commercial decision: an approver who did not run the test, and a reason the buyer can be shown. */
  public static void requireConcession(Verdict latest, boolean approver, String testedBy, String releasedBy, String reason) {
    if (latest != Verdict.FAIL) throw new QcRuleViolation("Only a lot whose latest test failed needs a concession");
    if (!approver) throw new QcRuleViolation("Only the owner or mill manager can release a failed lot under concession");
    if (releasedBy != null && releasedBy.equals(testedBy)) throw new QcRuleViolation("The person who ran the test cannot also release it under concession");
    if (reason == null || reason.trim().length() < 10) throw new QcRuleViolation("Write the concession reason (at least 10 characters), as the buyer may see it");
  }
}
