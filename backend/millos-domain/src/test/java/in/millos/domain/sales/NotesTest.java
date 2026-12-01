package in.millos.domain.sales;

import in.millos.domain.sales.Notes.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NotesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  static final LocalDate INV = LocalDate.of(2026, 10, 12), TODAY = LocalDate.of(2026, 11, 30);
  // 10 MT of rice at ₹4,200/qtl (taxable ₹4,20,000) at 5%; 2 MT of bran at ₹1,800.
  static List<InvoiceLine> invoice(String credited, String returned) {
    return List.of(new InvoiceLine(1, "RICE-HEAD-1121", d("10"), d("4200"), d("5"), d(credited), d("0"), d(returned)),
        new InvoiceLine(2, "BRAN", d("2"), d("1800"), d("5"), d("0"), d("0"), d("0")));
  }

  @Test
  void returnAtTheInvoiceRate() {
    List<Gst.Line> l = Notes.lines("CREDIT", "RETURN", INV, TODAY, invoice("0", "0"), List.of(new Change(1, d("2"), null)));
    assertEquals(d("84000.00"), l.get(0).taxable(), "2 MT x 10 x ₹4,200");
    Gst.Totals t = Gst.of(l, "36", "36");
    assertEquals(d("2100.00"), t.cgst());
    assertThrows(SalesRuleViolation.class, () -> Notes.lines("CREDIT", "RETURN", INV, TODAY, invoice("84000", "9"), List.of(new Change(1, d("2"), null))), "9 already back, 1 left");
  }

  @Test
  void rateReductionWithinWhatWasInvoiced() {
    List<Gst.Line> l = Notes.lines("CREDIT", "RATE_REDUCTION", INV, TODAY, invoice("0", "0"), List.of(new Change(1, d("10"), d("150"))));
    assertEquals(d("15000.00"), l.get(0).taxable(), "₹150 a quintal off 100 quintals");
    assertThrows(SalesRuleViolation.class, () -> Notes.lines("CREDIT", "RATE_REDUCTION", INV, TODAY, invoice("410000", "0"), List.of(new Change(1, d("10"), d("150")))),
        "only ₹10,000 left to credit");
    assertThrows(SalesRuleViolation.class, () -> Notes.lines("CREDIT", "RATE_REDUCTION", INV, TODAY, invoice("0", "0"), List.of(new Change(1, d("11"), d("10")))), "more than invoiced");
    assertThrows(SalesRuleViolation.class, () -> Notes.lines("CREDIT", "RATE_REDUCTION", INV, TODAY, invoice("0", "0"), List.of(new Change(9, d("1"), d("10")))), "not on the invoice");
  }

  @Test
  void debitNotesAreNotCapped() {
    List<Gst.Line> l = Notes.lines("DEBIT", "RATE_INCREASE", INV, TODAY, invoice("0", "0"), List.of(new Change(2, d("2"), d("100"))));
    assertEquals(d("2000.00"), l.get(0).taxable());
  }

  @Test
  void creditNoteDeadline() {
    assertEquals(LocalDate.of(2026, 11, 30), Notes.creditNoteDeadline(LocalDate.of(2026, 3, 31)), "FY 2025-26");
    assertEquals(LocalDate.of(2027, 11, 30), Notes.creditNoteDeadline(LocalDate.of(2026, 4, 1)), "FY 2026-27");
    Notes.lines("CREDIT", "RATE_REDUCTION", LocalDate.of(2026, 3, 31), TODAY, invoice("0", "0"), List.of(new Change(1, d("1"), d("10"))));
    assertThrows(SalesRuleViolation.class, () -> Notes.lines("CREDIT", "RATE_REDUCTION", LocalDate.of(2026, 3, 31), TODAY.plusDays(1), invoice("0", "0"), List.of(new Change(1, d("1"), d("10")))));
    Notes.lines("DEBIT", "RATE_INCREASE", LocalDate.of(2025, 3, 31), TODAY, invoice("0", "0"), List.of(new Change(1, d("1"), d("10"))));
  }

  @Test
  void reasonsNumbersAndApproval() {
    Notes.requireReason("CREDIT", "RETURN", "Two MT returned: broken grains above contract");
    assertThrows(SalesRuleViolation.class, () -> Notes.requireReason("CREDIT", "RATE_INCREASE", "Price revised upward"));
    assertThrows(SalesRuleViolation.class, () -> Notes.requireReason("DEBIT", "RATE_INCREASE", "short"));
    assertEquals("U1/26-27/C00001", Notes.number("U1", TODAY, "CREDIT", 1));
    assertEquals("U1/25-26/D00012", Notes.number("U1", LocalDate.of(2026, 3, 1), "DEBIT", 12));
    assertThrows(SalesRuleViolation.class, () -> Notes.requireApprover("rahul", "rahul"));
  }
}
