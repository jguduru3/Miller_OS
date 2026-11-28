package in.millos.domain.trace;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class LotGenealogyTest {
  private LotGenealogy sample() {
    LotGenealogy g = new LotGenealogy();
    g.link("TOKEN-1017", "PADDY-P1"); g.link("TOKEN-1018", "PADDY-P1"); g.link("PADDY-P1", "PB-55");
    g.link("PB-55", "MILL-88"); g.link("MILL-88", "SRTX-42"); g.link("SRTX-42", "PK-991"); g.link("PK-991", "INV-1206");
    return g;
  }

  @Test
  void tracesAPackingBatchBackToTheGateTokens() {
    Set<String> back = sample().upstream("PK-991");
    assertTrue(back.containsAll(Set.of("SRTX-42", "MILL-88", "PB-55", "PADDY-P1", "TOKEN-1017", "TOKEN-1018")));
    assertFalse(back.contains("INV-1206"));
  }

  @Test
  void tracesAGateTokenForwardToTheInvoice() {
    assertTrue(sample().downstream("TOKEN-1017").contains("INV-1206"));
  }

  @Test
  void refusesLinksThatWouldCreateACycle() {
    LotGenealogy g = sample();
    assertThrows(IllegalArgumentException.class, () -> g.link("INV-1206", "TOKEN-1017"));
  }
}
