package in.millos.domain.ledger;

import static org.junit.jupiter.api.Assertions.*;

import in.millos.domain.ledger.ChartOfAccounts.Kind;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ChartOfAccountsTest {
  @Test
  void standardAccountsAndNaturalBalances() {
    assertEquals(Kind.ASSET, ChartOfAccounts.STANDARD.get("1200").kind());
    assertEquals("Output IGST", ChartOfAccounts.STANDARD.get("2220").name());
    assertTrue(ChartOfAccounts.STANDARD.keySet().stream().allMatch(c -> c.compareTo("6000") < 0), "the mill's own accounts start at 6000");
    assertEquals(new BigDecimal("150"), ChartOfAccounts.natural(Kind.ASSET, new BigDecimal("200"), new BigDecimal("50")));
    assertEquals(new BigDecimal("150"), ChartOfAccounts.natural(Kind.INCOME, new BigDecimal("50"), new BigDecimal("200")));
    assertThrows(IllegalArgumentException.class, () -> ChartOfAccounts.kindOfCustom("PROFIT"));
  }
}
