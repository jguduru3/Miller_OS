package in.millos.domain.production;

import static org.junit.jupiter.api.Assertions.*;

import in.millos.domain.yield.Fraction;
import org.junit.jupiter.api.Test;

class OutputGradeTest {
  @Test
  void gradesFitTheirFraction() {
    assertTrue(OutputItems.fits(Fraction.HEAD_RICE, "RICE"));           // full grain
    assertTrue(OutputItems.fits(Fraction.BROKEN, "BROKEN"));            // Dubar, Mongra...
    assertTrue(OutputItems.fits(Fraction.REJECTION, "BROKEN"));
    assertTrue(OutputItems.fits(Fraction.BRAN, "BYPRODUCT"));
    assertFalse(OutputItems.fits(Fraction.HEAD_RICE, "BROKEN"));        // Dubar is not head rice
    assertFalse(OutputItems.fits(Fraction.BROKEN, "RICE"));
    assertFalse(OutputItems.fits(Fraction.BRAN, "PADDY"));
    assertFalse(OutputItems.fits(Fraction.BROKEN, null));
  }
}
