package in.millos.domain.metrics;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class ChangeTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  @Test
  void percentChangeIsRoundedToOneDecimal() {
    assertEquals(d("4.2"), Change.pct(d("2287"), d("2195")));
    assertEquals(d("-0.7"), Change.pct(d("4.27"), d("4.30")));
  }

  @Test
  void noPreviousValueMeansNoComparison() {
    assertNull(Change.pct(d("10"), BigDecimal.ZERO));
    assertNull(Change.pct(d("10"), null));
  }

  @Test
  void previousIsDerivedBackFromCurrentAndChange() {
    assertEquals(d("2194.8"), Change.previousFrom(d("2287"), d("4.2")));
  }
}
