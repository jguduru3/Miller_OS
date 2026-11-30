package in.millos.domain.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Credit and debit notes against a tax invoice (CGST Act s.34). A credit note returns goods, reduces the price or allows
 * for quality; a debit note raises the price. Tax is charged at the invoice line's rate with the invoice's own place of
 * supply. Credits on a line never exceed what was invoiced on it plus any debits; goods returned never exceed what was
 * dispatched. A credit note for an invoice must be issued by 30 November after the end of the invoice's financial year
 * (or the annual return, if filed earlier: the accountant watches that). Someone other than who asked approves it.
 */
public final class Notes {
  private Notes() {}

  public static final Set<String> CREDIT_REASONS = Set.of("RETURN", "RATE_REDUCTION", "QUALITY_ALLOWANCE", "OTHER");
  public static final Set<String> DEBIT_REASONS = Set.of("RATE_INCREASE", "OTHER");

  /** One invoice line as it stands: invoiced quantity and rate, and what earlier issued notes did to it. */
  public record InvoiceLine(long lineId, String item, BigDecimal qtyMt, BigDecimal ratePerQtl, BigDecimal gstPct,
                            BigDecimal creditedTaxable, BigDecimal debitedTaxable, BigDecimal returnedMt) {
    public BigDecimal taxable() { return new Gst.Line(item, qtyMt, ratePerQtl, gstPct).taxable(); }
  }
  /** What the note does to a line: quantity, and amount per quintal (for a return, the invoice rate). */
  public record Change(long lineId, BigDecimal qtyMt, BigDecimal ratePerQtl) {}

  public static void requireReason(String kind, String reasonCode, String reason) {
    if (!"CREDIT".equals(kind) && !"DEBIT".equals(kind)) throw new SalesRuleViolation("A note is a CREDIT or a DEBIT note");
    if (!("CREDIT".equals(kind) ? CREDIT_REASONS : DEBIT_REASONS).contains(reasonCode))
      throw new SalesRuleViolation("CREDIT".equals(kind) ? "A credit note is for RETURN, RATE_REDUCTION, QUALITY_ALLOWANCE or OTHER" : "A debit note is for RATE_INCREASE or OTHER");
    if (reason == null || reason.trim().length() < 10) throw new SalesRuleViolation("Explain the note (at least 10 characters); it is printed on the note");
  }

  /** Last day a credit note can be issued for an invoice: 30 November after its financial year (April to March) ends. */
  public static LocalDate creditNoteDeadline(LocalDate invoiceDate) {
    int fyEnd = invoiceDate.getMonthValue() >= 4 ? invoiceDate.getYear() + 1 : invoiceDate.getYear();
    return LocalDate.of(fyEnd, 11, 30);
  }

  /** Checks a note's changes against the invoice lines and returns the tax lines (item, quantity, per-quintal amount, rate). */
  public static List<Gst.Line> lines(String kind, String reasonCode, LocalDate invoiceDate, LocalDate today, List<InvoiceLine> invoice, List<Change> changes) {
    if ("CREDIT".equals(kind) && today.isAfter(creditNoteDeadline(invoiceDate)))
      throw new SalesRuleViolation("A credit note for an invoice of " + invoiceDate + " could be issued until " + creditNoteDeadline(invoiceDate) + " (CGST Act s.34(2))");
    if (changes == null || changes.isEmpty()) throw new SalesRuleViolation("Add at least one line to the note");
    boolean ret = "RETURN".equals(reasonCode);
    return changes.stream().map(c -> {
      InvoiceLine l = invoice.stream().filter(x -> x.lineId() == c.lineId()).findFirst()
          .orElseThrow(() -> new SalesRuleViolation("Line " + c.lineId() + " is not on this invoice"));
      if (c.qtyMt() == null || c.qtyMt().signum() <= 0) throw new SalesRuleViolation("Quantity on " + l.item() + " must be positive");
      if (c.qtyMt().compareTo(l.qtyMt()) > 0) throw new SalesRuleViolation("The note cannot cover more than the " + l.qtyMt().stripTrailingZeros().toPlainString() + " MT invoiced of " + l.item());
      BigDecimal rate = ret ? l.ratePerQtl() : c.ratePerQtl();
      if (rate == null || rate.signum() <= 0) throw new SalesRuleViolation("Give the amount per quintal on " + l.item());
      if (ret && c.qtyMt().add(l.returnedMt()).compareTo(l.qtyMt()) > 0)
        throw new SalesRuleViolation("Only " + l.qtyMt().subtract(l.returnedMt()).stripTrailingZeros().toPlainString() + " MT of " + l.item() + " is left to return");
      Gst.Line g = new Gst.Line(l.item(), c.qtyMt(), rate, l.gstPct());
      if ("CREDIT".equals(kind) && g.taxable().add(l.creditedTaxable()).compareTo(l.taxable().add(l.debitedTaxable())) > 0)
        throw new SalesRuleViolation("Credits on " + l.item() + " would exceed what was invoiced (₹" + l.taxable().add(l.debitedTaxable()).subtract(l.creditedTaxable()).setScale(2, RoundingMode.HALF_UP).toPlainString() + " left)");
      return g;
    }).toList();
  }

  /** Note number: the invoice series with C or D before the running number, e.g. U1/26-27/C00001 (16 characters at most). */
  public static String number(String plantCode, LocalDate day, String kind, int seq) {
    if (seq < 1 || seq > 99999) throw new SalesRuleViolation("Note numbers for the year are used up");
    int fyStart = day.getMonthValue() >= 4 ? day.getYear() : day.getYear() - 1;
    String no = plantCode + "/" + String.format("%02d-%02d", fyStart % 100, (fyStart + 1) % 100) + "/" + ("CREDIT".equals(kind) ? "C" : "D") + String.format("%05d", seq);
    if (no.length() > 16) throw new SalesRuleViolation("Plant code too long for a note number");
    return no;
  }

  public static void requireApprover(String requestedBy, String approver) {
    if (requestedBy != null && requestedBy.equals(approver)) throw new SalesRuleViolation("A note must be approved by someone other than who asked for it");
  }
}
