package in.millos.app.gate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * A weighment from the desk. Live weights carry the edge gateway's signed reading for this token ({@link SignedReading});
 * the desk only relays it. Manual weights carry mt and a reason and then wait for an approver.
 * mt and stable remain for mills that have explicitly turned signed readings off (tenant_setting 'weighbridge').
 */
public record WeighmentRequest(@Positive BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId, @Valid SignedReading reading) {

  public WeighmentRequest(BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId) { this(mt, stable, manual, reason, deviceId, null); }

  /** Exactly as returned by the edge gateway's GET /weight?token=… under "reading". */
  public record SignedReading(@NotBlank String device, @NotBlank String token, @NotNull @Positive Long kg, @NotNull Long signedAt,
                              @NotBlank String nonce, @NotBlank String signature) {}
}
