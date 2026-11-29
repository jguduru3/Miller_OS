package in.millos.domain.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Works out a paddy purchase bill from a weighed, quality-checked gate token.
 * Payable quantity = (gross - tare - bag weight) reduced by moisture and foreign matter above standard.
 * Money is rounded to paise; payable quantity to two decimals of a quintal, matching mandi practice.
 */
public final class PurchaseBillCalculator {
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
  private static final BigDecimal TEN = BigDecimal.TEN;
  private final PurchaseSettings s;

  public PurchaseBillCalculator(PurchaseSettings settings) { this.s = settings; }

  public PurchaseBill calculate(WeighedReceipt in) {
    if (in.grossMt() == null || in.tareMt() == null) throw new PurchaseRuleViolation("Both gross and tare weights are needed for a bill");
    if (in.moisturePct() == null || in.foreignMatterPct() == null) throw new PurchaseRuleViolation("Quality results (moisture and foreign matter) are needed for a bill");
    if (in.moisturePct().signum() < 0 || in.foreignMatterPct().signum() < 0 || in.foreignMatterPct().compareTo(BigDecimal.valueOf(30)) > 0)
      throw new PurchaseRuleViolation("Moisture and foreign matter must be recorded percentages (foreign matter 0 to 30%)");
    if (in.bags() < 0) throw new PurchaseRuleViolation("Bags cannot be negative");
    if (!in.type().isCustody() && (in.ratePerQuintal() == null || in.ratePerQuintal().signum() <= 0))
      throw new PurchaseRuleViolation("A purchase needs a positive rate per quintal");
    if (in.advanceOutstanding() != null && in.advanceOutstanding().signum() < 0) throw new PurchaseRuleViolation("Advance outstanding cannot be negative");
    if (in.tareMt().compareTo(in.grossMt()) >= 0) throw new PurchaseRuleViolation("Tare weight must be lower than gross weight");
    if (in.moisturePct().compareTo(s.moistureRejectPct()) > 0)
      throw new PurchaseRuleViolation("Moisture " + in.moisturePct() + "% is above the " + s.moistureRejectPct().stripTrailingZeros().toPlainString() + "% reject limit");

    BigDecimal net = in.grossMt().subtract(in.tareMt());
    BigDecimal bagWt = s.bagWeightKg().multiply(BigDecimal.valueOf(in.bags())).divide(THOUSAND);
    BigDecimal netPaddy = net.subtract(bagWt);
    if (netPaddy.signum() <= 0) throw new PurchaseRuleViolation("Bag weight is more than the net weight; check bags and weights");
    BigDecimal md = positive(in.moisturePct().subtract(s.moistureStandardPct()));
    BigDecimal fd = positive(in.foreignMatterPct().subtract(s.foreignMatterStandardPct()));
    BigDecimal factor = BigDecimal.ONE.subtract(md.add(fd).divide(HUNDRED));
    BigDecimal payableQtl = money(netPaddy.multiply(factor).multiply(TEN));

    boolean custody = in.type().isCustody();
    BigDecimal value = custody ? money(BigDecimal.ZERO) : money(payableQtl.multiply(in.ratePerQuintal()));
    BigDecimal hamali = money(s.hamaliPerBag().multiply(BigDecimal.valueOf(in.bags())));
    BigDecimal commission = in.type() == PurchaseType.BROKER ? money(value.multiply(s.brokerCommissionPct()).divide(HUNDRED)) : money(BigDecimal.ZERO);
    BigDecimal adv = in.advanceOutstanding() == null ? BigDecimal.ZERO : in.advanceOutstanding();
    BigDecimal advance = custody ? money(BigDecimal.ZERO) : money(adv.min(value));
    BigDecimal sellerHamali = s.hamaliBorneBy() == HamaliBorneBy.SELLER ? hamali : BigDecimal.ZERO;
    BigDecimal netPayable = money(positive(value.subtract(advance).subtract(sellerHamali)));
    BigDecimal millHamali = s.hamaliBorneBy() == HamaliBorneBy.MILL ? hamali : BigDecimal.ZERO;
    BigDecimal landed = custody || payableQtl.signum() == 0 ? money(BigDecimal.ZERO)
        : value.add(commission).add(millHamali).divide(payableQtl, 2, RoundingMode.HALF_UP);

    return new PurchaseBill(net, bagWt, md, fd, payableQtl, value, advance, hamali, commission, netPayable, landed, custody);
  }

  private static BigDecimal positive(BigDecimal v) { return v.signum() < 0 ? BigDecimal.ZERO : v; }
  private static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }
}
