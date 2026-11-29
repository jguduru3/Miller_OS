package in.millos.domain.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InventoryRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
  private static FifoAgeing.Movement m(int daysAgo, String qty) { return new FifoAgeing.Movement(NOW.minus(daysAgo, ChronoUnit.DAYS), d(qty)); }

  @Test
  void outflowsUseUpTheOldestStockFirst() {
    FifoAgeing.Ageing a = FifoAgeing.of(List.of(m(200, "100"), m(120, "50"), m(40, "30"), m(10, "20"), m(5, "-120")), NOW);
    // 120 out: the 100 from 200 days ago, then 20 of the 50 from 120 days ago. Left: 30 (120 d), 30 (40 d), 20 (10 d).
    assertEquals(0, a.over180().signum());
    assertEquals(d("30"), a.d91to180());
    assertEquals(d("30"), a.d31to90());
    assertEquals(d("20"), a.upTo30());
    assertEquals(d("80"), a.total());
    assertEquals(Long.valueOf(120), a.oldestDays());
  }

  @Test
  void emptyStockHasNoAge() {
    FifoAgeing.Ageing a = FifoAgeing.of(List.of(m(50, "10"), m(1, "-10")), NOW);
    assertEquals(0, a.total().signum());
    assertNull(a.oldestDays());
  }

  @Test
  void bucketEdgesAreInclusive() {
    FifoAgeing.Ageing a = FifoAgeing.of(List.of(m(30, "1"), m(90, "2"), m(180, "4"), m(181, "8")), NOW);
    assertEquals(d("1"), a.upTo30()); assertEquals(d("2"), a.d31to90()); assertEquals(d("4"), a.d91to180()); assertEquals(d("8"), a.over180());
  }

  @Test
  void transfersMoveRealQuantitiesBetweenDifferentPlaces() {
    new Transfer("Silo 1", "Godown A", "PADDY-1121", d("12.500"));
    assertThrows(StockRuleViolation.class, () -> new Transfer("Silo 1", "silo 1 ", "PADDY-1121", d("1")));
    assertThrows(StockRuleViolation.class, () -> new Transfer("Silo 1", "Godown A", "PADDY-1121", d("0")));
    assertThrows(StockRuleViolation.class, () -> new Transfer("Silo 1", "Godown A", " ", d("1")));
    assertThrows(StockRuleViolation.class, () -> new Transfer("Silo 1", null, "PADDY-1121", d("1")));
    assertThrows(StockRuleViolation.class, () -> new Transfer("Silo 1", "Godown A", "PADDY-1121", d("1.0005")));
  }

  @Test
  void aCountOutsideToleranceIsDecidedBySomeoneElse() {
    assertThrows(StockRuleViolation.class, () -> CountDecision.require("PENDING", false, "store", "store2", true, null));
    assertThrows(StockRuleViolation.class, () -> CountDecision.require("PENDING", true, "owner", "owner", true, null));
    assertThrows(StockRuleViolation.class, () -> CountDecision.require("PENDING", true, "store", "owner", false, " "));
    assertThrows(StockRuleViolation.class, () -> CountDecision.require("POSTED", true, "store", "owner", true, null));
    CountDecision.require("PENDING", true, "store", "owner", true, null);
    CountDecision.require("PENDING", true, "store", "owner", false, "Recount: stack C hidden behind bags");
  }
}
