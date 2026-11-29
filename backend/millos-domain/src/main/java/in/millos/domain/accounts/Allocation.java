package in.millos.domain.accounts;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Settles money against open documents (invoices for receipts, purchase bills for payments): oldest first, never more
 * than a document still owes. What is left over stays on account as an advance.
 */
public final class Allocation {
  private Allocation() {}

  public record Open(String ref, BigDecimal outstanding) {}
  public record Applied(String ref, BigDecimal amount) {}
  public record Result(List<Applied> applied, BigDecimal onAccount) {}

  /** Documents must be given oldest first. */
  public static Result oldestFirst(BigDecimal amount, List<Open> open) {
    if (amount == null || amount.signum() <= 0) throw new AccountsRuleViolation("Amount must be positive");
    if (amount.scale() > 2) throw new AccountsRuleViolation("Amount is in rupees and paise (2 decimals)");
    BigDecimal left = amount;
    List<Applied> out = new ArrayList<>();
    for (Open o : open) {
      if (left.signum() == 0) break;
      if (o.outstanding().signum() <= 0) continue;
      BigDecimal take = left.min(o.outstanding());
      out.add(new Applied(o.ref(), take));
      left = left.subtract(take);
    }
    return new Result(out, left);
  }
}
