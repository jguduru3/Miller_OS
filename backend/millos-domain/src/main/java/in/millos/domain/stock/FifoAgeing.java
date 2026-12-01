package in.millos.domain.stock;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Age of the stock on hand at one location, first in first out: every outflow uses up the oldest receipts first,
 * so what remains is the newest. Buckets: up to 30 days, 31-90, 91-180, over 180.
 */
public final class FifoAgeing {
  private FifoAgeing() {}

  public record Movement(Instant at, BigDecimal qtyMt) {}
  public record Ageing(BigDecimal upTo30, BigDecimal d31to90, BigDecimal d91to180, BigDecimal over180, Long oldestDays) {
    public BigDecimal total() { return upTo30.add(d31to90).add(d91to180).add(over180); }
  }
  private static final class Layer { final Instant at; BigDecimal qty; Layer(Instant at, BigDecimal qty) { this.at = at; this.qty = qty; } }

  /** Movements in time order (inflows positive, outflows negative). Outflows beyond the stock on hand are ignored. */
  public static Ageing of(List<Movement> movements, Instant now) {
    Deque<Layer> layers = new ArrayDeque<>();
    for (Movement m : movements) {
      if (m.qtyMt().signum() > 0) { layers.addLast(new Layer(m.at(), m.qtyMt())); continue; }
      BigDecimal out = m.qtyMt().negate();
      while (out.signum() > 0 && !layers.isEmpty()) {
        Layer first = layers.peekFirst();
        if (first.qty.compareTo(out) <= 0) { out = out.subtract(first.qty); layers.pollFirst(); }
        else { first.qty = first.qty.subtract(out); out = BigDecimal.ZERO; }
      }
    }
    BigDecimal a = BigDecimal.ZERO, b = BigDecimal.ZERO, c = BigDecimal.ZERO, d = BigDecimal.ZERO;
    Long oldest = null;
    for (Layer l : layers) {
      long days = Math.max(0, Duration.between(l.at, now).toDays());
      if (oldest == null || days > oldest) oldest = days;
      if (days <= 30) a = a.add(l.qty); else if (days <= 90) b = b.add(l.qty); else if (days <= 180) c = c.add(l.qty); else d = d.add(l.qty);
    }
    return new Ageing(a, b, c, d, oldest);
  }
}
