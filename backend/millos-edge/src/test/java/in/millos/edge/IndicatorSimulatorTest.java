package in.millos.edge;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IndicatorSimulatorTest {
  @Test
  void simulatedFramesSettleIntoAStableReadingNearTheTarget() {
    IndicatorSimulator sim = new IndicatorSimulator(42L);
    sim.load(28420);
    IndicatorFrameParser parser = new IndicatorFrameParser();
    StabilityDetector d = new StabilityDetector(5, 20);
    boolean stable = false;
    int frames = 0;
    while (!stable && frames < 40) { stable = d.offer(parser.parse(sim.nextFrame()).orElseThrow()); frames++; }
    assertTrue(stable, "stable within 40 frames");
    assertTrue(frames > 5, "not stable instantly: the vehicle settles first");
    assertTrue(Math.abs(d.stableKg().getAsLong() - 28420) <= 20);
  }

  @Test
  void emptyPlatformReadsZero() {
    IndicatorSimulator sim = new IndicatorSimulator(1L);
    sim.unload();
    for (int i = 0; i < 30; i++) sim.nextFrame();
    assertEquals(0L, new IndicatorFrameParser().parse(sim.nextFrame()).orElseThrow().kg());
  }

  @Test
  void weightStateRendersJsonForTheDesk() {
    assertEquals("{\"kg\":28420,\"stable\":true,\"connected\":true}", new WeightState(28420L, true, true).toJson());
    assertEquals("{\"kg\":null,\"stable\":false,\"connected\":false}", new WeightState(null, false, false).toJson());
  }
}
