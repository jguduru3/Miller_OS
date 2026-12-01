package in.millos.domain.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SalesRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  @Test
  void vehicleNumbersAreRealRegistrations() {
    assertEquals("PB 10 AB 4521", VehicleNumber.normalise("pb10ab4521"));
    assertEquals("DL 1 C 1234", VehicleNumber.normalise("DL-1C-1234"));
    assertEquals("TS 09 UB 12", VehicleNumber.normalise("TS 09 UB 12"));
    assertEquals("22 BH 1234 AA", VehicleNumber.normalise("22BH1234AA"));
    assertThrows(SalesRuleViolation.class, () -> VehicleNumber.normalise("tgfhg"));
    assertThrows(SalesRuleViolation.class, () -> VehicleNumber.normalise("PB 10 AB 0000"));
    assertThrows(SalesRuleViolation.class, () -> VehicleNumber.normalise("1234"));
    assertThrows(SalesRuleViolation.class, () -> VehicleNumber.normalise(null));
  }

  @Test
  void gstWithinTheStateIsSplitAcrossTheStateIsIntegrated() {
    // 20 MT at ₹4,500/qtl = ₹9,00,000 taxable; rice 5% GST.
    var lines = List.of(new Gst.Line("RICE-HEAD-1121", d("20"), d("4500"), d("5")));
    Gst.Totals in = Gst.of(lines, "03", "03");
    assertEquals(d("900000.00"), in.taxable());
    assertEquals(d("22500.00"), in.cgst());
    assertEquals(d("22500.00"), in.sgst());
    assertEquals(0, in.igst().signum());
    assertEquals(d("945000.00"), in.total());
    Gst.Totals out = Gst.of(lines, "03", "27");
    assertTrue(out.interState());
    assertEquals(d("45000.00"), out.igst());
    assertEquals(0, out.cgst().signum());
    assertEquals(d("945000.00"), out.total());
  }

  @Test
  void hsnCodesForInvoices() {
    assertEquals("1006", Gst.hsnFor("RICE-HEAD-1121"));
    assertEquals("1006", Gst.hsnFor("CUSTODY-RICE-BROKEN"));
    assertEquals("100610", Gst.hsnFor("PADDY-1121"));
    assertEquals("2302", Gst.hsnFor("BRAN"));
    assertEquals("1213", Gst.hsnFor("HUSK"));
  }

  @Test
  void gstInputsAreChecked() {
    assertThrows(SalesRuleViolation.class, () -> new Gst.Line("RICE", d("0"), d("1"), d("5")));
    assertThrows(SalesRuleViolation.class, () -> new Gst.Line("RICE", d("1"), d("1"), d("40")));
    assertThrows(SalesRuleViolation.class, () -> Gst.of(List.of(), "03", "03"));
    assertThrows(SalesRuleViolation.class, () -> Gst.of(List.of(new Gst.Line("RICE", d("1"), d("1"), d("5"))), "Punjab", "03"));
  }

  @Test
  void creditLimitAndCashCustomers() {
    assertTrue(Credit.check(d("1000000"), d("400000"), d("600000")).withinLimit());
    assertFalse(Credit.check(d("1000000"), d("400000"), d("600001")).withinLimit());
    assertTrue(Credit.check(null, BigDecimal.ZERO, d("5000000")).withinLimit(), "cash customer who owes nothing");
    assertFalse(Credit.check(null, d("1"), d("1")).withinLimit(), "cash customer who still owes");
    assertThrows(SalesRuleViolation.class, () -> Credit.requireOverride(false, "sales", "sales2", "Long-standing buyer, pays in 30 days"));
    assertThrows(SalesRuleViolation.class, () -> Credit.requireOverride(true, "owner", "owner", "Long-standing buyer, pays in 30 days"));
    assertThrows(SalesRuleViolation.class, () -> Credit.requireOverride(true, "sales", "owner", "ok"));
    Credit.requireOverride(true, "sales", "owner", "Long-standing buyer, pays in 30 days");
  }

  @Test
  void rupeesUseIndianGrouping() {
    assertEquals("₹12,39,000", Credit.rupees(d("1239000")));
    assertEquals("₹10,00,000", Credit.rupees(d("1000000")));
    assertEquals("₹1,25,43,210", Credit.rupees(d("12543210.4")));
    assertEquals("₹999", Credit.rupees(d("999")));
    assertEquals("₹1,000", Credit.rupees(d("1000")));
    assertEquals("-₹50,000", Credit.rupees(d("-50000")));
  }

  @Test
  void riceLeavesOnlyFromAReleasedLot() {
    Dispatching.requireQc("BRAN", null, null);
    Dispatching.requireQc("RICE-HEAD-1121", "SRTX-U1-0001", "RELEASED");
    Dispatching.requireQc("CUSTODY-RICE-HEAD-1121", "MILL-U1-0002", "RELEASED_UNDER_CONCESSION");
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireQc("RICE-HEAD-1121", null, null));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireQc("RICE-BROKEN", "SRTX-U1-0001", "HELD"));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireQc("RICE-BROKEN", "SRTX-U1-0001", "NOT_TESTED"));
  }

  @Test
  void quantitiesEwayAndNumbering() {
    Dispatching.requireQuantity("RICE", d("5"), d("5"));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireQuantity("RICE", d("5.001"), d("5")));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireQuantity("RICE", d("0"), d("5")));
    assertFalse(Dispatching.needsEwayBill(d("50000")));
    assertTrue(Dispatching.needsEwayBill(d("50000.01")));
    assertEquals(1, Dispatching.ewayValidityDays(200));
    assertEquals(2, Dispatching.ewayValidityDays(201));
    assertEquals(5, Dispatching.ewayValidityDays(950));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.ewayValidityDays(0));
    assertEquals("331009876543", Dispatching.requireEwayNumber("3310 0987 6543"));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireEwayNumber("12345"));
    assertEquals("26-27", Dispatching.financialYear(LocalDate.of(2026, 11, 29)));
    assertEquals("25-26", Dispatching.financialYear(LocalDate.of(2026, 3, 31)));
    assertEquals("26-27", Dispatching.financialYear(LocalDate.of(2026, 4, 1)));
    assertEquals("U1/26-27/00042", Dispatching.invoiceNumber("U1", LocalDate.of(2026, 11, 29), 42));
    assertThrows(SalesRuleViolation.class, () -> Dispatching.invoiceNumber("MIRYALGUDA", LocalDate.of(2026, 11, 29), 1));
    String irn = Dispatching.irn("03AAACV1234E1Z5", "2026-27", "INV", "U1/26-27/00042");
    assertEquals(64, irn.length());
    assertNotEquals(irn, Dispatching.irn("03AAACV1234E1Z5", "2026-27", "INV", "U1/26-27/00043"));
  }

  @Test
  void bagsMakeSense() {
    Dispatching.requireBags("RICE", new BigDecimal("25"), 500);   // 50 kg bags
    Dispatching.requireBags("RICE", new BigDecimal("25"), 1000);  // 25 kg bags
    Dispatching.requireBags("RICE", new BigDecimal("25"), null);  // not given
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireBags("RICE", new BigDecimal("25"), 50), "500 kg a bag");
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireBags("RICE", new BigDecimal("1"), 500), "2 kg a bag");
    assertThrows(SalesRuleViolation.class, () -> Dispatching.requireBags("RICE", new BigDecimal("1"), 0));
  }
}
