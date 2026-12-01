package in.millos.domain.gst;

import in.millos.domain.gst.GstReturns.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GstReturnsTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  static final YearMonth NOV = YearMonth.of(2026, 11);
  static final String MILL = "36AABCV1234F1Z7";

  // Mill in Telangana (36). Rice 5% (packed), bran 5%, loose rice 0%.
  static Invoice inv(String no, int day, String buyer, String gstin, String pos, String item, String qty, String rate, String pct, String item2, String qty2, String rate2, String pct2) {
    List<InvoiceLine> lines = item2 == null ? List.of(new InvoiceLine(item, d(qty), d(rate), d(pct)))
        : List.of(new InvoiceLine(item, d(qty), d(rate), d(pct)), new InvoiceLine(item2, d(qty2), d(rate2), d(pct2)));
    var t = in.millos.domain.sales.Gst.of(lines.stream().map(l -> new in.millos.domain.sales.Gst.Line(l.item(), l.qtyMt(), l.ratePerQtl(), l.gstPct())).toList(), "36", pos);
    return new Invoice(no, LocalDate.of(2026, 11, day), buyer, gstin, pos, t.taxable(), t.cgst(), t.sgst(), t.igst(), t.total(), lines);
  }

  @Test
  void sectionsAnd3b() {
    List<Invoice> invs = List.of(
        inv("U1/26-27/00001", 3, "Sri Venkateswara Traders", "36AABCS1234K1Z5", "36", "RICE-HEAD-1121", "10", "4200", "5", "BRAN", "2", "1800", "5"),   // B2B intra
        inv("U1/26-27/00002", 5, "Gulf Star Imports", "27AABCG1234M1Z2", "27", "RICE-HEAD-1121", "20", "4000", "5", null, null, null, null),           // B2B inter
        inv("U1/26-27/00003", 9, "Walk-in buyer", null, "29", "RICE-HEAD-1121", "3", "4200", "5", null, null, null, null),                             // B2CL: ₹1,32,300 inter
        inv("U1/26-27/00004", 12, "Local shop", null, "36", "RICE-BROKEN", "2", "2600", "5", null, null, null, null),                                   // B2CS intra
        inv("U1/26-27/00005", 15, "Kirana", null, "36", "RICE-HEAD-1121", "5", "3800", "0", null, null, null, null));                                  // exempt (loose)
    Report r = GstReturns.build(NOV, MILL, "36", invs);
    assertEquals(2, r.b2b().size());
    assertEquals(d("456000.00"), r.b2b().get(0).rows().get(0).taxable(), "10 MT x 10 x 4,200 + 2 x 10 x 1,800 at 5%");
    assertEquals(d("11400.00"), r.b2b().get(0).rows().get(0).cgst());
    assertEquals(d("40000.00"), r.b2b().get(1).rows().get(0).igst(), "inter-state: IGST 5% of 8,00,000");
    assertEquals(1, r.b2cl().size(), "₹1,32,300 to another state, unregistered: B2CL");
    assertEquals(1, r.b2cs().size());
    assertEquals(d("52000.00"), r.b2cs().get(0).taxable());
    assertEquals(List.of(new Exempt("INTRAB2C", d("190000.00"))), r.exempt());
    // 3B: taxable 4,56,000 + 8,00,000 + 1,26,000 + 52,000 = 14,34,000.
    assertEquals(d("1434000.00"), r.gstr3b().taxable());
    assertEquals(d("46300.00"), r.gstr3b().igst(), "40,000 + 6,300");
    assertEquals(d("12700.00"), r.gstr3b().cgst(), "11,400 + 1,300");
    assertEquals(d("190000.00"), r.gstr3b().exempt());
    BigDecimal[] ka = r.gstr3b().interStateUnregisteredByState().get("29");
    assertEquals(d("126000.00"), ka[0], "3.2: inter-state to unregistered, Karnataka: taxable");
    assertEquals(d("6300.00"), ka[1], "3.2: IGST");
    assertEquals(List.of(), r.checks());
    assertEquals(1, r.documents().size());
    assertEquals("U1/26-27/00001", r.documents().get(0).from());
    assertEquals(5, r.documents().get(0).issued());
  }

  @Test
  void hsnSplitB2bAndB2c() {
    Report r = GstReturns.build(NOV, MILL, "36", List.of(
        inv("U1/26-27/00001", 3, "Traders", "36AABCS1234K1Z5", "36", "RICE-HEAD-1121", "10", "4200", "5", "BRAN", "2", "1800", "5"),
        inv("U1/26-27/00002", 4, "Shop", null, "36", "RICE-BROKEN", "2", "2600", "5", null, null, null, null)));
    assertEquals(3, r.hsn().size(), "rice B2B, bran B2B, rice B2C");
    Hsn rice = r.hsn().stream().filter(h -> h.b2b() && h.hsn().equals("1006")).findFirst().orElseThrow();
    assertEquals(d("10"), rice.qtyMt());
    assertEquals(d("441000.00"), rice.value(), "4,20,000 + 21,000 tax");
    assertTrue(r.hsn().stream().anyMatch(h -> !h.b2b() && h.hsn().equals("1006")));
  }

  @Test
  void checksForTheAccountant() {
    Invoice bad = inv("U1/26-27/00001", 3, "Traders", "36ABC", "36", "RICE-HEAD-1121", "1", "4200", "5", null, null, null, null);
    Invoice shipped = inv("U1/26-27/00004", 3, "Traders", "36AABCS1234K1Z5", "29", "RICE-HEAD-1121", "1", "4200", "5", null, null, null, null);
    Invoice off = new Invoice("U1/26-27/00005", LocalDate.of(2026, 11, 4), "X", null, "36", d("999"), d("1"), d("1"), d("0"), d("1001"),
        List.of(new InvoiceLine("RICE-HEAD-1121", d("1"), d("4200"), d("5"))));
    Report r = GstReturns.build(NOV, MILL, "36", List.of(bad, shipped, off));
    assertTrue(r.checks().stream().anyMatch(c -> c.level().equals("ERROR") && c.message().contains("not a valid GSTIN")));
    assertTrue(r.checks().stream().anyMatch(c -> c.level().equals("WARNING") && c.message().contains("differs from the buyer's GSTIN state")));
    assertTrue(r.checks().stream().anyMatch(c -> c.invoiceNo().equals("U1/26-27/00005") && c.message().contains("differ from its lines")));
    assertTrue(r.checks().stream().anyMatch(c -> c.message().contains("2 numbers are missing")), "00002 and 00003");
    assertEquals(2, r.documents().get(0).missingNumbers());
  }

  @Test
  void millGstinAndPeriod() {
    assertThrows(GstReturnRuleViolation.class, () -> GstReturns.build(NOV, null, "36", List.of()));
    assertThrows(GstReturnRuleViolation.class, () -> GstReturns.build(NOV, "27AABCV1234F1Z7", "36", List.of()), "GSTIN of another state");
    assertThrows(GstReturnRuleViolation.class, () -> GstReturns.build(YearMonth.of(2026, 10), MILL, "36",
        List.of(inv("U1/26-27/00001", 3, "T", null, "36", "BRAN", "1", "1800", "5", null, null, null, null))));
    assertEquals("112026", GstReturns.portalPeriod(NOV));
  }

  @Test
  void filingOnceWithArn() {
    LocalDate dec5 = LocalDate.of(2026, 12, 5);
    GstReturns.requireFiling("GSTR1", NOV, "AA3611260123456", dec5);
    assertThrows(GstReturnRuleViolation.class, () -> GstReturns.requireFiling("GSTR1", YearMonth.of(2026, 12), "AA3611260123456", dec5), "month not over");
    assertThrows(GstReturnRuleViolation.class, () -> GstReturns.requireFiling("GSTR1", NOV, "12345", dec5));
    assertThrows(GstReturnRuleViolation.class, () -> GstReturns.requireFiling("GSTR9", NOV, "AA3611260123456", dec5));
  }

  @Test
  void creditAndDebitNotes() {
    List<Invoice> invs = List.of(
        inv("U1/26-27/00001", 3, "Sri Venkateswara Traders", "36AABCS1234K1Z5", "36", "RICE-HEAD-1121", "10", "4200", "5", null, null, null, null),
        inv("U1/26-27/00002", 9, "Walk-in buyer", null, "29", "RICE-HEAD-1121", "3", "4200", "5", null, null, null, null),
        inv("U1/26-27/00003", 12, "Local shop", null, "36", "RICE-BROKEN", "2", "2600", "5", null, null, null, null));
    LocalDate d20 = LocalDate.of(2026, 11, 20);
    List<Note> notes = List.of(
        // 2 MT returned by the registered buyer: credit ₹84,000 + tax.
        new Note("U1/26-27/C00001", "C", d20, "Sri Venkateswara Traders", "36AABCS1234K1Z5", "36", "U1/26-27/00001", LocalDate.of(2026, 11, 3), d("441000"), true, d("88200"),
            List.of(new InvoiceLine("RICE-HEAD-1121", d("2"), d("4200"), d("5")))),
        // ₹100 a quintal off the B2CL invoice: CDNUR.
        new Note("U1/26-27/C00002", "C", d20, "Walk-in buyer", null, "29", "U1/26-27/00002", LocalDate.of(2026, 11, 9), d("132300"), false, d("3150"),
            List.of(new InvoiceLine("RICE-HEAD-1121", d("3"), d("100"), d("5")))),
        // ₹100 a quintal more on the local shop: netted into B2CS.
        new Note("U1/26-27/D00001", "D", d20, "Local shop", null, "36", "U1/26-27/00003", LocalDate.of(2026, 11, 12), d("54600"), false, d("2100"),
            List.of(new InvoiceLine("RICE-BROKEN", d("2"), d("100"), d("5")))));
    Report r = GstReturns.build(NOV, MILL, "36", invs, notes);
    assertEquals(1, r.cdnr().size());
    assertEquals(d("84000.00"), r.cdnr().get(0).rows().get(0).taxable());
    assertEquals(1, r.cdnur().size(), "credit on a B2CL invoice");
    assertEquals(d("54000.00"), r.b2cs().get(0).taxable(), "52,000 + 2,000 debit");
    // 3B: 4,20,000 + 1,26,000 + 52,000 - 84,000 - 3,000 + 2,000 = 5,13,000.
    assertEquals(d("513000.00"), r.gstr3b().taxable());
    assertEquals(d("6150.00"), r.gstr3b().igst(), "6,300 - 150");
    assertEquals(d("123000.00"), r.gstr3b().interStateUnregisteredByState().get("29")[0]);
    Hsn rice = r.hsn().stream().filter(h -> h.b2b() && h.hsn().equals("1006")).findFirst().orElseThrow();
    assertEquals(d("8"), rice.qtyMt(), "10 MT less 2 returned");
    assertEquals(3, r.documents().size(), "invoices, credit notes, debit notes");
    assertEquals("CREDIT", r.documents().get(1).kind());
    assertEquals(3, r.notes());
  }
}
