package in.millos.domain.cmr;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One agency agreement for one rice type. Delivered counts only depot-accepted acknowledgements. */
public record CmrObligation(BigDecimal paddyReceivedMt, BigDecimal outturnPct, BigDecimal deliveredAcceptedMt, LocalDate deadline, BigDecimal riceCapacityMtPerDay) {}
