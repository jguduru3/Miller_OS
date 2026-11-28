package in.millos.domain.yield;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MassBalanceTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  private Map<Fraction, BigDecimal> outputs(String husk) {
    Map<Fraction, BigDecimal> m = new EnumMap<>(Fraction.class);
    m.put(Fraction.HEAD_RICE, d("51500")); m.put(Fraction.BROKEN, d("13000")); m.put(Fraction.REJECTION, d("1500"));
    m.put(Fraction.BRAN, d("9500")); m.put(Fraction.HUSK, d(husk)); m.put(Fraction.MOISTURE_LOSS, d("3500"));
    return m;
  }

  @Test
  void balancedLotReportsYieldsAndNoException() {
    MassBalanceResult r = new MassBalance(d("0.5")).evaluate(d("100000"), outputs("21000"));
    assertEquals(d("51.50"), r.headRiceYieldPct());
    assertEquals(d("66.00"), r.totalRiceOutturnPct());
    assertEquals(0, r.unaccountedKg().signum());
    assertFalse(r.exception());
  }

  @Test
  void unaccountedLossBeyondToleranceRaisesAnException() {
    MassBalanceResult r = new MassBalance(d("0.5")).evaluate(d("100000"), outputs("19000"));
    assertEquals(0, d("2000").compareTo(r.unaccountedKg()));
    assertEquals(d("2.00"), r.unaccountedPct());
    assertTrue(r.exception());
  }

  @Test
  void outputsHeavierThanInputAreAlsoAnException() {
    MassBalanceResult r = new MassBalance(d("0.5")).evaluate(d("100000"), outputs("23000"));
    assertTrue(r.unaccountedKg().signum() < 0);
    assertTrue(r.exception());
  }

  @Test
  void zeroInputIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> new MassBalance(d("0.5")).evaluate(BigDecimal.ZERO, outputs("21000")));
  }
}
