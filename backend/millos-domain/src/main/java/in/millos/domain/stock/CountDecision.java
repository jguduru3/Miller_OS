package in.millos.domain.stock;

/**
 * A physical count outside tolerance waits for a decision. The owner or mill manager decides, never the person who
 * counted; rejecting needs a reason (the count is redone, the book is not touched).
 */
public final class CountDecision {
  private CountDecision() {}

  public static void require(String status, boolean approver, String countedBy, String decidedBy, boolean approve, String reason) {
    if (!"PENDING".equals(status)) throw new StockRuleViolation("This count has already been decided");
    if (!approver) throw new StockRuleViolation("Only the owner or mill manager can decide a count outside tolerance");
    if (decidedBy != null && decidedBy.equals(countedBy)) throw new StockRuleViolation("The person who counted cannot also approve the count");
    if (!approve && (reason == null || reason.isBlank())) throw new StockRuleViolation("Give the reason for rejecting the count");
  }
}
