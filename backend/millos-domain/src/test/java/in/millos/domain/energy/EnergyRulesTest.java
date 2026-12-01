package in.millos.domain.energy;

import in.millos.domain.energy.EnergyRules.Day;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EnergyRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

  @Test
  void readingsInOrderAndForward() {
    EnergyRules.requireReading("GRID", LocalDate.of(2026, 11, 30), d("125000"), TODAY, d("125420"), null, TODAY);
    assertThrows(EnergyRuleViolation.class, () -> EnergyRules.requireReading("GRID", TODAY, d("125000"), TODAY, d("125420"), null, TODAY), "one a day");
    assertThrows(EnergyRuleViolation.class, () -> EnergyRules.requireReading("GRID", LocalDate.of(2026, 11, 30), d("125000"), TODAY, d("124999"), null, TODAY));
    assertThrows(EnergyRuleViolation.class, () -> EnergyRules.requireReading("GRID", null, null, TODAY.plusDays(1), d("1"), null, TODAY));
    assertThrows(EnergyRuleViolation.class, () -> EnergyRules.requireReading("GRID", null, null, TODAY, d("1"), d("40"), TODAY), "diesel only on a generator");
    EnergyRules.requireReading("DG", null, null, TODAY, d("3400"), d("40"), TODAY);
  }

  @Test
  void unitsThroughTheMultiplyingFactor() {
    assertEquals(d("8400.00"), EnergyRules.units(d("12500.0"), d("12542.0"), d("200")), "HT meter: 42 on the register x MF 200");
    assertEquals(d("42.00"), EnergyRules.units(d("12500"), d("12542"), BigDecimal.ONE));
  }

  @Test
  void costOfAPeriod() {
    // 7 days: 56,000 grid kWh at ₹7.50 = ₹4,20,000; 500 kVA x ₹475 x 7/30 = ₹55,416.67; 120 L diesel x ₹92 = ₹11,040.
    EnergyRules.Cost c = EnergyRules.cost(d("56000"), d("7.5"), d("500"), d("475"), 7, d("120"), d("92"), d("1400"));
    assertEquals(d("420000.00"), c.gridCost());
    assertEquals(d("55416.67"), c.demandCost());
    assertEquals(d("11040.00"), c.dieselCost());
    assertEquals(d("486456.67"), c.total());
    assertEquals(d("347.47"), c.perMt());
    assertNull(EnergyRules.cost(d("100"), d("7.5"), d("0"), d("475"), 1, d("0"), d("92"), d("0")).perMt());
  }

  @Test
  void intensityAndSolarShare() {
    assertEquals(d("40.0"), EnergyRules.intensity(d("8000"), d("200")));
    assertNull(EnergyRules.intensity(d("8000"), d("0")));
    assertEquals(d("25.0"), EnergyRules.solarSharePct(d("2000"), d("8000")));
  }

  @Test
  void unusualDaysAgainstRecentNormal() {
    List<Day> prev = new ArrayList<>();
    for (int i = 1; i <= 10; i++) prev.add(new Day(TODAY.minusDays(i), d("8000"), d("200"), null, null));   // 40 kWh/MT normal
    assertEquals(List.of(), EnergyRules.flags(new Day(TODAY, d("9600"), d("200"), null, null), prev), "48 kWh/MT is exactly 20% up: not flagged");
    assertEquals(List.of("HIGH_INTENSITY"), EnergyRules.flags(new Day(TODAY, d("9700"), d("200"), null, null), prev));
    assertEquals(List.of("IDLE_CONSUMPTION"), EnergyRules.flags(new Day(TODAY, d("900"), d("0"), null, null), prev), "900 kWh with no milling (over 10% of 8,000)");
    assertEquals(List.of(), EnergyRules.flags(new Day(TODAY, d("700"), d("0"), null, null), prev));
    assertEquals(List.of("DG_INEFFICIENT"), EnergyRules.flags(new Day(TODAY, d("8000"), d("200"), d("200"), d("100")), prev), "2 kWh per litre");
    assertEquals(List.of(), EnergyRules.flags(new Day(TODAY, d("9700"), d("200"), null, null), prev.subList(0, 4)), "too few days to judge");
  }
}
