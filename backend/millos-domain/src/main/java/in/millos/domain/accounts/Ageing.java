package in.millos.domain.accounts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Receivable and payable ageing by document date: up to 30 days, 31-60, 61-90, over 90. */
public final class Ageing {
  private Ageing() {}
  public enum Bucket { D0_30, D31_60, D61_90, OVER_90 }

  public static Bucket of(LocalDate documentDate, LocalDate today) {
    long d = Math.max(0, ChronoUnit.DAYS.between(documentDate, today));
    return d <= 30 ? Bucket.D0_30 : d <= 60 ? Bucket.D31_60 : d <= 90 ? Bucket.D61_90 : Bucket.OVER_90;
  }

  public record Totals(BigDecimal d0to30, BigDecimal d31to60, BigDecimal d61to90, BigDecimal over90) {
    public static Totals zero() { return new Totals(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO); }
    public Totals add(Bucket b, BigDecimal amt) {
      return switch (b) {
        case D0_30 -> new Totals(d0to30.add(amt), d31to60, d61to90, over90);
        case D31_60 -> new Totals(d0to30, d31to60.add(amt), d61to90, over90);
        case D61_90 -> new Totals(d0to30, d31to60, d61to90.add(amt), over90);
        case OVER_90 -> new Totals(d0to30, d31to60, d61to90, over90.add(amt));
      };
    }
    public BigDecimal total() { return d0to30.add(d31to60).add(d61to90).add(over90); }
  }
}
