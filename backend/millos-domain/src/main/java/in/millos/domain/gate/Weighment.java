package in.millos.domain.gate;

import java.math.BigDecimal;

/** One reading from a weighbridge. Live readings carry the indicator's stability flag; manual ones a reason. */
public record Weighment(BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId) {
  public static Weighment live(BigDecimal mt, boolean stable, String deviceId) { return new Weighment(mt, stable, false, null, deviceId); }
  public static Weighment manual(BigDecimal mt, String reason, String deviceId) { return new Weighment(mt, false, true, reason, deviceId); }
}
