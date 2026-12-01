package in.millos.domain.analytics;

import java.util.ArrayList;
import java.util.List;

/**
 * Forecasts from a mill's own history, kept simple and explainable: Holt's linear exponential smoothing (a level and a
 * trend, each updated as new weeks come in). Each forecast comes with an 80% range from the past one-step errors, widening
 * with distance. With fewer than 8 weeks of history there is no forecast: guessing would mislead more than it helps.
 */
public final class Forecast {
  private Forecast() {}
  public static final int MIN_HISTORY = 8;

  public record Point(int step, double value, double low, double high) {}
  public record Result(boolean enough, List<Point> points, double level, double trendPerStep, String note) {}

  public static Result holt(List<Double> series, int horizon, double alpha, double beta) {
    if (series == null || series.size() < MIN_HISTORY)
      return new Result(false, List.of(), 0, 0, "Not enough history: at least " + MIN_HISTORY + " weeks are needed for a forecast");
    double level = series.get(0), trend = series.get(1) - series.get(0), sq = 0; int n = 0;
    for (int i = 1; i < series.size(); i++) {
      double predicted = level + trend, actual = series.get(i);
      if (i >= 2) { sq += (actual - predicted) * (actual - predicted); n++; }
      double last = level;
      level = alpha * actual + (1 - alpha) * (level + trend);
      trend = beta * (level - last) + (1 - beta) * trend;
    }
    double sigma = n > 0 ? Math.sqrt(sq / n) : 0;
    List<Point> pts = new ArrayList<>();
    for (int h = 1; h <= horizon; h++) {
      double v = Math.max(0, level + h * trend), spread = 1.2816 * sigma * Math.sqrt(h);
      pts.add(new Point(h, round(v), round(Math.max(0, v - spread)), round(v + spread)));
    }
    return new Result(true, pts, round(level), round(trend), null);
  }

  /** Days the stock lasts at the recent daily use; null when nothing is being used. */
  public static Double daysOfCover(double stock, double dailyUse) {
    return dailyUse <= 0 ? null : round(stock / dailyUse);
  }

  static double round(double v) { return Math.round(v * 10) / 10.0; }
}
