package in.millos.edge;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.OptionalLong;

/**
 * A weight is stable when the last N readings sit within a tolerance band and the indicator
 * has not flagged any of them as moving. The captured value is the median of that window.
 */
public final class StabilityDetector {
  private final int window;
  private final long toleranceKg;
  private final Deque<Reading> last = new ArrayDeque<>();

  public StabilityDetector(int window, long toleranceKg) {
    if (window < 2) throw new IllegalArgumentException("window must be at least 2");
    this.window = window; this.toleranceKg = toleranceKg;
  }

  public boolean offer(Reading r) {
    last.addLast(r);
    while (last.size() > window) last.removeFirst();
    return isStable();
  }

  public boolean isStable() {
    if (last.size() < window) return false;
    long min = Long.MAX_VALUE, max = Long.MIN_VALUE;
    for (Reading r : last) {
      if (Boolean.FALSE.equals(r.indicatorStable())) return false;
      min = Math.min(min, r.kg()); max = Math.max(max, r.kg());
    }
    return max - min <= toleranceKg;
  }

  public OptionalLong stableKg() {
    if (!isStable()) return OptionalLong.empty();
    long[] v = last.stream().mapToLong(Reading::kg).sorted().toArray();
    return OptionalLong.of(v.length % 2 == 1 ? v[v.length / 2] : Math.round((v[v.length / 2 - 1] + v[v.length / 2]) / 2.0));
  }

  @Override public String toString() { return "StabilityDetector" + Arrays.toString(last.toArray()); }
}
