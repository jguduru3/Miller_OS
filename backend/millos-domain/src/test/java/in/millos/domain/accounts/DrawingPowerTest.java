package in.millos.domain.accounts;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class DrawingPowerTest {
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @Test
  void stockAndReceivablesLessMarginsLessCreditors() {
    // ₹2 Cr stock at 25% margin = 1.5 Cr; ₹50 L receivables at 40% = 30 L; less ₹20 L creditors = ₹1.6 Cr
    DrawingPower.Result r = DrawingPower.compute(d("20000000"), d("5000000"), d("2000000"), d("25"), d("40"), d("0"));
    assertEquals(d("15000000.00"), r.stockAfterMargin());
    assertEquals(d("3000000.00"), r.receivablesAfterMargin());
    assertEquals(d("16000000.00"), r.drawingPower());
    assertNull(r.limit());
  }

  @Test
  void cappedAtTheLimitAndNeverNegative() {
    assertEquals(d("10000000"), DrawingPower.compute(d("20000000"), d("5000000"), d("2000000"), d("25"), d("40"), d("10000000")).drawingPower());
    assertEquals(d("0.00"), DrawingPower.compute(d("1000000"), d("0"), d("5000000"), d("25"), d("40"), d("0")).drawingPower());
  }
}
