package in.millos.edge;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StabilityDetectorTest {
  @Test
  void becomesStableAfterEnoughReadingsWithinTolerance() {
    StabilityDetector d = new StabilityDetector(5, 20);
    long[] settling = {28100, 28390, 28410, 28425, 28420, 28418, 28422};
    boolean[] expected = {false, false, false, false, false, false, true};
    for (int i = 0; i < settling.length; i++) assertEquals(expected[i], d.offer(new Reading(settling[i], null)), "reading " + i);
    assertEquals(28420L, d.stableKg().getAsLong(), "median of the stable window");
  }

  @Test
  void indicatorUnstableFlagOverridesTheWindow() {
    StabilityDetector d = new StabilityDetector(3, 20);
    d.offer(new Reading(28420, true)); d.offer(new Reading(28420, true));
    assertFalse(d.offer(new Reading(28420, false)));
  }

  @Test
  void aJumpResetsStability() {
    StabilityDetector d = new StabilityDetector(3, 20);
    for (int i = 0; i < 3; i++) d.offer(new Reading(28420, true));
    assertTrue(d.isStable());
    assertFalse(d.offer(new Reading(29500, true)));
    assertTrue(d.stableKg().isEmpty());
  }
}
