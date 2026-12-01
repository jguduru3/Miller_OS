package in.millos.domain.analytics;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ForecastTest {
  @Test
  void steadyGrowthIsCarriedForwardWithANarrowRange() {
    List<Double> weeks = List.of(100.0, 110.0, 120.0, 130.0, 140.0, 150.0, 160.0, 170.0, 180.0, 190.0);
    Forecast.Result r = Forecast.holt(weeks, 4, 0.5, 0.3);
    assertTrue(r.enough());
    assertEquals(200.0, r.points().get(0).value(), 1.0);   // the next week continues the +10 a week
    assertEquals(230.0, r.points().get(3).value(), 2.0);
    assertEquals(r.points().get(0).low(), r.points().get(0).value(), 1.0);   // a perfect line: almost no spread
  }

  @Test
  void noisyHistoryGivesAWiderRangeFurtherOut() {
    List<Double> weeks = List.of(120.0, 60.0, 140.0, 80.0, 150.0, 70.0, 130.0, 90.0, 140.0, 75.0);
    Forecast.Result r = Forecast.holt(weeks, 4, 0.5, 0.2);
    Forecast.Point first = r.points().get(0), last = r.points().get(3);
    assertTrue(first.high() - first.low() > 40, "a noisy history is uncertain");
    assertTrue(last.high() - last.low() > first.high() - first.low(), "the range widens with distance");
    assertTrue(first.low() >= 0, "arrivals are never forecast below zero");
  }

  @Test
  void tooLittleHistoryGivesNoForecast() {
    Forecast.Result r = Forecast.holt(List.of(10.0, 12.0, 11.0), 4, 0.5, 0.3);
    assertFalse(r.enough());
    assertTrue(r.points().isEmpty());
    assertTrue(r.note().contains("at least 8 weeks"));
  }

  @Test
  void stockCover() {
    assertEquals(12.5, Forecast.daysOfCover(500, 40));
    assertNull(Forecast.daysOfCover(500, 0));
  }
}
