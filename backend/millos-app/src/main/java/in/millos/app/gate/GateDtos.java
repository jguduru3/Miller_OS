package in.millos.app.gate;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

record OpenTokenRequest(@NotNull UUID plantId, @NotBlank String vehicleNo, boolean tempVehicle, @NotBlank String driverName,
                        @Pattern(regexp = "^\\d{10}$") String driverPhone, @NotBlank String partyName,
                        @Pattern(regexp = "DIRECT|BROKER|CMR|JOB_WORK") String purchaseType, String variety, @Positive int bags,
                        UUID cmrAgreementId) {}

record QualityRequest(@NotNull @DecimalMin("0") @DecimalMax("40") BigDecimal moisturePct, @NotNull @DecimalMin("0") @DecimalMax("20") BigDecimal foreignMatterPct, String variety) {}

record RejectRequest(@NotBlank String reason) {}

record UnloadRequest(@NotBlank String godown, String stack, @Positive int bags) {}

/** Moisture and foreign matter come from the lab result stored on the token; values sent here are ignored. */
record BillRequest(@NotNull @Positive BigDecimal ratePerQuintal, @NotNull @DecimalMin("0") BigDecimal advanceOutstanding,
                   BigDecimal moisturePct, BigDecimal foreignMatterPct) {}

record ApproveRequest(String note) {}

record CancelRequest(@NotBlank String reason) {}

record TokenView(UUID id, int tokenNo, String stage, long version, BigDecimal netMt, boolean manualWeight, boolean manualPendingApproval) {}

record BoardCard(UUID id, int tokenNo, String vehicleNo, String party, String purchaseType, String variety, int bags, String stage, int waitingMinutes) {}
