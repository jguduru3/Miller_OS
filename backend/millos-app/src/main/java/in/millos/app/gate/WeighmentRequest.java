package in.millos.app.gate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/** Live readings come from the edge gateway with the indicator's stability verdict; manual entries need a reason. */
public record WeighmentRequest(@NotNull @Positive BigDecimal mt, boolean stable, boolean manual, String reason, @NotBlank String deviceId) {}
