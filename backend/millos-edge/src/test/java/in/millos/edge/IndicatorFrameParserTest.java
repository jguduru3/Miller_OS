package in.millos.edge;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IndicatorFrameParserTest {
  private final IndicatorFrameParser p = new IndicatorFrameParser();

  @Test
  void readsStableGrossFrame() {
    Reading r = p.parse("ST,GS,+0028420kg").orElseThrow();
    assertEquals(28420L, r.kg());
    assertEquals(Boolean.TRUE, r.indicatorStable());
  }

  @Test
  void readsUnstableFrame() {
    assertEquals(Boolean.FALSE, p.parse("US,GS,+0028390kg").orElseThrow().indicatorStable());
  }

  @Test
  void readsNegativeNetFrame() {
    assertEquals(-20L, p.parse("ST,NT,-0000020kg").orElseThrow().kg());
  }

  @Test
  void readsPlainNumericStreamWithoutStabilityFlag() {
    Reading r = p.parse("  28420\r\n").orElseThrow();
    assertEquals(28420L, r.kg());
    assertNull(r.indicatorStable());
  }

  @Test
  void ignoresNoise() {
    assertTrue(p.parse("").isEmpty());
    assertTrue(p.parse("ERR 03").isEmpty());
    assertTrue(p.parse("ST,GS,+00ab420kg").isEmpty());
  }
}
