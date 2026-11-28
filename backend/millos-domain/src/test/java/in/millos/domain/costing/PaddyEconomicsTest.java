package in.millos.domain.costing;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class PaddyEconomicsTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  @Test
  void effectiveCostIncludesEveryCostOfGettingPaddyIntoTheGodown() {
    PaddyLotCost c = new PaddyLotCost(d("100"), d("400000"), d("10000"), d("600"), d("5000"), d("1"));
    assertEquals(d("419600.00"), c.effectiveCost());
    assertEquals(d("4196.00"), c.effectiveCostPerQuintal());
  }

  @Test
  void contributionPerTonneComparesRecoverableValueWithEffectiveCost() {
    PaddyLotCost c = new PaddyLotCost(d("100"), d("400000"), d("10000"), d("600"), d("5000"), d("1"));
    RecoveryProfile r = new RecoveryProfile(d("0.52"), d("98000"), d("0.13"), d("28000"), d("0.095"), d("18000"), d("0.21"), d("4000"));
    PaddyContribution x = new PaddyEconomics().contribution(c, r, d("1200"));
    assertEquals(d("571500.00"), x.recoverableValue());
    assertEquals(d("139900.00"), x.contribution());
    assertEquals(d("13990.00"), x.contributionPerMt());
  }
}
