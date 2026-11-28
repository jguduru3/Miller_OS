package in.millos.app.sync;

import in.millos.app.gate.WeighmentRequest;
import java.math.BigDecimal;

/** JSON body of an offline weighment command from the edge gateway. */
public record WeighmentPayload(BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId) {
  public WeighmentRequest toRequest() { return new WeighmentRequest(mt, stable, manual, reason, deviceId); }
}
