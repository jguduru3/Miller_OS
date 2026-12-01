package in.millos.domain.accounts;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Drawing power on a cash-credit limit, as Indian banks compute it from the monthly stock statement:
 * stock value less the stock margin, plus eligible receivables less their margin, less sundry creditors (unpaid suppliers
 * financed the stock, not the bank), never below zero and never above the sanctioned limit. Margins and the receivables
 * age come from the mill's sanction letter (mill settings).
 */
public final class DrawingPower {
  private DrawingPower() {}

  public record Result(BigDecimal stockAfterMargin, BigDecimal receivablesAfterMargin, BigDecimal creditors, BigDecimal computed,
                       BigDecimal limit, BigDecimal drawingPower) {}

  public static Result compute(BigDecimal stockValue, BigDecimal eligibleReceivables, BigDecimal creditors,
                               BigDecimal stockMarginPct, BigDecimal receivablesMarginPct, BigDecimal sanctionedLimit) {
    BigDecimal hundred = BigDecimal.valueOf(100);
    BigDecimal s = stockValue.multiply(hundred.subtract(stockMarginPct)).divide(hundred, 2, RoundingMode.HALF_UP);
    BigDecimal r = eligibleReceivables.multiply(hundred.subtract(receivablesMarginPct)).divide(hundred, 2, RoundingMode.HALF_UP);
    BigDecimal computed = s.add(r).subtract(creditors).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    BigDecimal limit = sanctionedLimit == null || sanctionedLimit.signum() <= 0 ? null : sanctionedLimit;
    return new Result(s, r, creditors.setScale(2, RoundingMode.HALF_UP), computed, limit, limit == null ? computed : computed.min(limit));
  }
}
