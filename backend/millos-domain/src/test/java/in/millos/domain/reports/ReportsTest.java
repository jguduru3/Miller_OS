package in.millos.domain.reports;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReportsTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  @Test
  void marginOfAMillingLot() {
    // 400 qtl paddy at ₹2,450/qtl landed = ₹9,80,000. Outputs at recent prices: 206 qtl head rice @ ₹4,200, 53 broken @ ₹2,600,
    // 38 bran @ ₹1,800, 85 husk @ ₹400 = 8,65,200 + 1,37,800 + 68,400 + 34,000 = ₹11,05,400.
    var outs = List.of(new LotMargin.Output("HEAD_RICE", "RICE-HEAD-1121", d("206"), d("4200")), new LotMargin.Output("BROKEN", "RICE-BROKEN", d("53"), d("2600")),
        new LotMargin.Output("BRAN", "BRAN", d("38"), d("1800")), new LotMargin.Output("HUSK", "HUSK", d("85"), d("400")));
    LotMargin.Result r = LotMargin.of(d("400"), d("2450"), outs);
    assertTrue(r.complete());
    assertEquals(d("980000.00"), r.paddyCost());
    assertEquals(d("1105400.00"), r.outputValue());
    assertEquals(d("125400.00"), r.margin());
    assertEquals(d("12.80"), r.marginPct());
    assertEquals(d("313.50"), r.marginPerQtlPaddy());
  }

  @Test
  void missingPricesAndCostsAreNamedNotGuessed() {
    var outs = List.of(new LotMargin.Output("HEAD_RICE", "RICE-HEAD-1121", d("206"), d("4200")), new LotMargin.Output("BRAN", "BRAN", d("38"), null),
        new LotMargin.Output("REJECTION", "RICE-REJECTION", d("0"), null));
    LotMargin.Result r = LotMargin.of(d("400"), d("2450"), outs);
    assertFalse(r.complete());
    assertEquals(List.of("BRAN"), r.missingPrices(), "a zero output needs no price");
    assertNull(r.margin());
    LotMargin.Result noCost = LotMargin.of(d("400"), null, List.of(new LotMargin.Output("HUSK", "HUSK", d("85"), d("400"))));
    assertFalse(noCost.paddyCostKnown());
    assertNull(noCost.paddyCost());
    assertEquals(d("34000.00"), noCost.outputValue());
  }

  @Test
  void alertSeverityAndOrder() {
    assertEquals(Alert.Severity.HIGH, Alert.receivable(91));
    assertEquals(Alert.Severity.MEDIUM, Alert.receivable(61));
    assertEquals(Alert.Severity.LOW, Alert.receivable(60));
    assertEquals(Alert.Severity.HIGH, Alert.waiting(24));
    assertEquals(Alert.Severity.MEDIUM, Alert.waiting(3));
    List<Alert> o = Alert.ordered(List.of(new Alert("BELOW_MINIMUM", Alert.Severity.MEDIUM, 2, null, "stock"),
        new Alert("RECEIVABLE_OVER_90", Alert.Severity.HIGH, 3, d("500000"), "accounts"),
        new Alert("PAYMENTS_PENDING", Alert.Severity.HIGH, 1, d("900000"), "accounts"),
        new Alert("QC_HOLDS", Alert.Severity.MEDIUM, 0, null, "qc")));
    assertEquals(List.of("PAYMENTS_PENDING", "RECEIVABLE_OVER_90", "BELOW_MINIMUM"), o.stream().map(Alert::code).toList(), "zero-count alerts dropped");
  }

  @Test
  void dailyMessageReadsWellOnAPhone() {
    DailySummary s = new DailySummary(LocalDate.of(2026, 11, 29), "Veer Basmati", 14, d("312.45"), d("7650000"), d("280"), d("182.3"), d("51.44"),
        d("120"), d("540000"), d("1200000"), d("980000"), d("150000"), d("60000"),
        List.of(new Alert("PAYMENTS_PENDING", Alert.Severity.HIGH, 1, d("900000"), "accounts"), new Alert("BELOW_MINIMUM", Alert.Severity.MEDIUM, 2, null, "stock")));
    String t = s.text();
    assertTrue(t.startsWith("Veer Basmati — 29 Nov 2026\n"));
    assertTrue(t.contains("Paddy in: 312.5 MT from 14 trucks (₹76,50,000)"));
    assertTrue(t.contains("head rice 51.4%"));
    assertTrue(t.contains("Received ₹12,00,000 · paid ₹9,80,000"));
    assertTrue(t.endsWith("2 items need attention (1 urgent)."));
    DailySummary quiet = new DailySummary(LocalDate.of(2026, 11, 29), "M", 1, d("10"), d("0"), d("0"), d("0"), null, d("0"), d("0"), d("0"), d("0"), d("0"), d("0"), List.of());
    assertTrue(quiet.text().contains("from 1 truck (₹0)"));
    assertTrue(quiet.text().endsWith("Nothing waiting for you."));
    assertFalse(quiet.text().contains("head rice"));
  }
}
