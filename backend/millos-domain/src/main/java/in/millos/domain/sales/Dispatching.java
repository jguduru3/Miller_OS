package in.millos.domain.sales;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Set;

/** Rules a dispatch must meet before the vehicle leaves: quantities, QC release, e-way bill, invoice numbering. */
public final class Dispatching {
  /** Above this consignment value (₹) an e-way bill is required for movement of goods. */
  public static final BigDecimal EWAY_THRESHOLD = new BigDecimal("50000");
  static final Set<String> RELEASED = Set.of("RELEASED", "RELEASED_UNDER_CONCESSION");
  private Dispatching() {}

  /** Rice (own or custody) is traceable: it leaves only from a lot that QC has released. By-products need no lot. */
  public static boolean needsReleasedLot(String item) {
    String i = item == null ? "" : item.toUpperCase();
    return i.startsWith("RICE-") || i.startsWith("CUSTODY-RICE-");
  }

  public static void requireQc(String item, String lotNo, String lotState) {
    if (!needsReleasedLot(item)) return;
    if (lotNo == null) throw new SalesRuleViolation(item + " is dispatched from a lot; choose the lot so QC release and traceability are kept");
    if (!RELEASED.contains(lotState))
      throw new SalesRuleViolation("Lot " + lotNo + " is not released by QC (" + (lotState == null ? "NOT_TESTED" : lotState) + "); it cannot be dispatched");
  }

  public static void requireQuantity(String item, BigDecimal qtyMt, BigDecimal remainingMt) {
    if (qtyMt == null || qtyMt.signum() <= 0) throw new SalesRuleViolation("Dispatch quantity must be positive on " + item);
    if (qtyMt.compareTo(remainingMt) > 0)
      throw new SalesRuleViolation("Only " + remainingMt.stripTrailingZeros().toPlainString() + " MT of " + item + " remains on the order");
  }

  public static boolean needsEwayBill(BigDecimal invoiceTotal) { return invoiceTotal.compareTo(EWAY_THRESHOLD) > 0; }

  /** Validity of an e-way bill for normal cargo: one day per 200 km or part of it. */
  public static int ewayValidityDays(int distanceKm) {
    if (distanceKm <= 0 || distanceKm > 4000) throw new SalesRuleViolation("Distance must be between 1 and 4000 km");
    return (distanceKm + 199) / 200;
  }

  /** E-way bill numbers are 12 digits. */
  public static String requireEwayNumber(String n) {
    String s = n == null ? "" : n.replaceAll("\\s", "");
    if (!s.matches("\\d{12}")) throw new SalesRuleViolation("An e-way bill number has 12 digits");
    return s;
  }

  /** Indian financial year, April to March: 2026-11-29 is FY 2026-27, written "26-27". */
  public static String financialYear(LocalDate d) {
    int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
    return String.format("%02d-%02d", start % 100, (start + 1) % 100);
  }

  /** GST invoice number: unique per financial year, at most 16 characters (plant/FY/sequence, e.g. U1/26-27/00042). */
  public static String invoiceNumber(String plantCode, LocalDate d, int seq) {
    String n = plantCode + "/" + financialYear(d) + "/" + String.format("%05d", seq);
    if (n.length() > 16) throw new SalesRuleViolation("Invoice number " + n + " is longer than the 16 characters GST allows; use a shorter plant code");
    return n;
  }

  /** Invoice Reference Number: SHA-256 of supplier GSTIN, financial year, document type and number (as the e-invoice system computes it). */
  public static String irn(String supplierGstin, String fy, String docType, String docNo) {
    try {
      byte[] h = MessageDigest.getInstance("SHA-256").digest((supplierGstin + fy + docType + docNo).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(h);
    } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }

  /** Bags on a dispatch line, when given: positive, and a bag weight of 10 to 100 kg (catches 50 bags typed for 25 MT). */
  public static void requireBags(String item, java.math.BigDecimal qtyMt, Integer bags) {
    if (bags == null) return;
    if (bags <= 0) throw new SalesRuleViolation("Bags on " + item + " must be more than zero");
    java.math.BigDecimal kgPerBag = qtyMt.multiply(java.math.BigDecimal.valueOf(1000)).divide(java.math.BigDecimal.valueOf(bags), 1, java.math.RoundingMode.HALF_UP);
    if (kgPerBag.compareTo(java.math.BigDecimal.TEN) < 0 || kgPerBag.compareTo(java.math.BigDecimal.valueOf(100)) > 0)
      throw new SalesRuleViolation(bags + " bags for " + qtyMt.stripTrailingZeros().toPlainString() + " MT of " + item + " is " + kgPerBag.toPlainString()
          + " kg a bag; check the bag count (10 to 100 kg a bag)");
  }
}
