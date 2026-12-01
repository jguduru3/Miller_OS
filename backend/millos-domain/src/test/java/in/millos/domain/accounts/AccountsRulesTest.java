package in.millos.domain.accounts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AccountsRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  @Test
  void receiptsSettleOldestInvoicesFirstAndKeepTheRestOnAccount() {
    var open = List.of(new Allocation.Open("U1/26-27/00001", d("100000")), new Allocation.Open("U1/26-27/00002", d("0")), new Allocation.Open("U1/26-27/00003", d("50000")));
    Allocation.Result r = Allocation.oldestFirst(d("120000"), open);
    assertEquals(2, r.applied().size());
    assertEquals(d("100000"), r.applied().get(0).amount());
    assertEquals("U1/26-27/00003", r.applied().get(1).ref());
    assertEquals(d("20000"), r.applied().get(1).amount());
    assertEquals(0, r.onAccount().signum());
    Allocation.Result more = Allocation.oldestFirst(d("200000"), open);
    assertEquals(d("50000"), more.onAccount());
    assertThrows(AccountsRuleViolation.class, () -> Allocation.oldestFirst(d("0"), open));
    assertThrows(AccountsRuleViolation.class, () -> Allocation.oldestFirst(d("10.001"), open));
  }

  @Test
  void bankModesCarryTheirReference() {
    assertNull(Money.requireReference("CASH", ""));
    assertEquals("SBIN226123456789", Money.requireReference("NEFT", "sbin 2261 2345 6789"));
    assertEquals("123456", Money.requireReference("CHEQUE", "123456"));
    assertEquals("412345678901", Money.requireReference("UPI", "4123 4567 8901"));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireReference("RTGS", ""));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireReference("CHEQUE", "12345"));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireReference("UPI", "abc"));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireReference("HAWALA", "x"));
  }

  @Test
  void cashReceiptsStopBelowTwoLakhADay() {
    Money.requireCashReceiptAllowed("CASH", d("199999.99"), BigDecimal.ZERO);
    assertThrows(AccountsRuleViolation.class, () -> Money.requireCashReceiptAllowed("CASH", d("200000"), BigDecimal.ZERO));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireCashReceiptAllowed("CASH", d("100000"), d("100000")), "two cash receipts the same day");
    Money.requireCashReceiptAllowed("NEFT", d("5000000"), BigDecimal.ZERO);
  }

  @Test
  void cashPaymentsAboveTenThousandOnlyToCultivators() {
    Money.requireCashPaymentAllowed("CASH", d("10000"), BigDecimal.ZERO, false);
    assertThrows(AccountsRuleViolation.class, () -> Money.requireCashPaymentAllowed("CASH", d("10000.01"), BigDecimal.ZERO, false));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireCashPaymentAllowed("CASH", d("6000"), d("5000"), false));
    Money.requireCashPaymentAllowed("CASH", d("150000"), BigDecimal.ZERO, true);
    Money.requireCashPaymentAllowed("RTGS", d("900000"), BigDecimal.ZERO, false);
  }

  @Test
  void paymentApprovalIsMakerChecker() {
    assertThrows(AccountsRuleViolation.class, () -> Money.requireApproval(false, "acct", "acct2", true, null));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireApproval(true, "owner", "owner", true, null));
    assertThrows(AccountsRuleViolation.class, () -> Money.requireApproval(true, "acct", "owner", false, ""));
    Money.requireApproval(true, "acct", "owner", true, null);
  }

  @Test
  void ageingBuckets() {
    LocalDate today = LocalDate.of(2026, 11, 29);
    assertEquals(Ageing.Bucket.D0_30, Ageing.of(today.minusDays(30), today));
    assertEquals(Ageing.Bucket.D31_60, Ageing.of(today.minusDays(31), today));
    assertEquals(Ageing.Bucket.D61_90, Ageing.of(today.minusDays(90), today));
    assertEquals(Ageing.Bucket.OVER_90, Ageing.of(today.minusDays(91), today));
    Ageing.Totals t = Ageing.Totals.zero().add(Ageing.Bucket.D0_30, d("5")).add(Ageing.Bucket.OVER_90, d("7"));
    assertEquals(d("12"), t.total());
  }

  @Test
  void tallyVouchersBalanceAndEscape() {
    TallyVoucher v = new TallyVoucher("Sales", "U1/26-27/00001", LocalDate.of(2026, 11, 29), "Sharma & Sons", "Invoice <rice>")
        .debit("Sharma & Sons", d("189000")).credit("Sales @5%", d("180000")).credit("Output IGST", d("9000"));
    String x = v.xml();
    assertTrue(x.contains("<DATE>20261129</DATE>"));
    assertTrue(x.contains("<LEDGERNAME>Sharma &amp; Sons</LEDGERNAME><ISDEEMEDPOSITIVE>Yes</ISDEEMEDPOSITIVE><AMOUNT>-189000.00</AMOUNT>"));
    assertTrue(x.contains("<AMOUNT>9000.00</AMOUNT>"));
    assertTrue(x.contains("Invoice &lt;rice&gt;"));
    TallyVoucher bad = new TallyVoucher("Receipt", "RC-1", LocalDate.of(2026, 11, 29), "X", "").debit("Bank", d("100")).credit("X", d("99.99"));
    assertFalse(bad.balanced());
    assertThrows(AccountsRuleViolation.class, bad::xml);
    assertThrows(AccountsRuleViolation.class, () -> new TallyVoucher("Journalish", "1", LocalDate.now(), "X", ""));
    assertThrows(AccountsRuleViolation.class, () -> v.debit("X", d("-1")));
    String env = TallyVoucher.envelope("Demo Rice Mill", List.of(v));
    assertTrue(env.startsWith("<?xml") && env.contains("<SVCURRENTCOMPANY>Demo Rice Mill</SVCURRENTCOMPANY>") && env.trim().endsWith("</ENVELOPE>"));
  }
}
