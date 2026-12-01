package in.millos.domain.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * GST on goods sold. Within the mill's state: CGST + SGST, half each; to another state: IGST. Quantities in MT,
 * rates per quintal (1 MT = 10 quintals). Each line's tax is rounded to paise; the invoice total is the sum.
 */
public final class Gst {
  private static final BigDecimal TEN = BigDecimal.TEN, HUNDRED = BigDecimal.valueOf(100), TWO = BigDecimal.valueOf(2);
  private Gst() {}

  public record Line(String item, BigDecimal qtyMt, BigDecimal ratePerQtl, BigDecimal gstPct) {
    public Line {
      if (item == null || item.isBlank()) throw new SalesRuleViolation("Each line needs an item");
      if (qtyMt == null || qtyMt.signum() <= 0) throw new SalesRuleViolation("Quantity must be positive on " + item);
      if (ratePerQtl == null || ratePerQtl.signum() <= 0) throw new SalesRuleViolation("Rate must be positive on " + item);
      if (gstPct == null || gstPct.signum() < 0 || gstPct.compareTo(BigDecimal.valueOf(28)) > 0) throw new SalesRuleViolation("GST rate on " + item + " must be between 0 and 28%");
    }
    public BigDecimal taxable() { return qtyMt.multiply(TEN).multiply(ratePerQtl).setScale(2, RoundingMode.HALF_UP); }
  }

  /** HSN code printed on the invoice: rice 1006 (paddy 100610), bran 2302, husk 1213, else 1006. */
  public static String hsnFor(String item) {
    String i = item == null ? "" : item.toUpperCase().replaceFirst("^CUSTODY-", "");
    if (i.startsWith("PADDY")) return "100610";
    if (i.startsWith("BRAN")) return "2302";
    if (i.startsWith("HUSK")) return "1213";
    return "1006";
  }

  public record Totals(BigDecimal taxable, BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal total, boolean interState) {}

  public static Totals of(List<Line> lines, String supplierState, String placeOfSupply) {
    if (lines == null || lines.isEmpty()) throw new SalesRuleViolation("Add at least one line");
    if (supplierState == null || placeOfSupply == null || !supplierState.matches("\\d{2}") || !placeOfSupply.matches("\\d{2}"))
      throw new SalesRuleViolation("The mill's state and the place of supply are needed as two-digit GST state codes");
    boolean inter = !supplierState.equals(placeOfSupply);
    BigDecimal taxable = BigDecimal.ZERO, cgst = BigDecimal.ZERO, sgst = BigDecimal.ZERO, igst = BigDecimal.ZERO;
    for (Line l : lines) {
      BigDecimal t = l.taxable();
      taxable = taxable.add(t);
      if (inter) igst = igst.add(t.multiply(l.gstPct()).divide(HUNDRED, 2, RoundingMode.HALF_UP));
      else {
        BigDecimal half = t.multiply(l.gstPct()).divide(HUNDRED.multiply(TWO), 2, RoundingMode.HALF_UP);
        cgst = cgst.add(half); sgst = sgst.add(half);
      }
    }
    return new Totals(taxable, cgst, sgst, igst, taxable.add(cgst).add(sgst).add(igst), inter);
  }
}
