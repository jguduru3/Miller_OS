package in.millos.app.sync;

import in.millos.app.gate.WeighmentRequest;
import java.math.BigDecimal;

/** JSON body of an offline weighment command. Live weights carry the edge gateway's signed reading. */
public record WeighmentPayload(BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId, WeighmentRequest.SignedReading reading) {
  public WeighmentRequest toRequest() { return new WeighmentRequest(mt, stable, manual, reason, deviceId, reading); }
}
