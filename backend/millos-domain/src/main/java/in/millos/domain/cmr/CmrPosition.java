package in.millos.domain.cmr;

import java.math.BigDecimal;

public record CmrPosition(BigDecimal riceDueMt, BigDecimal balanceMt, long daysLeft, BigDecimal requiredPaceMtPerDay, BigDecimal projectedShortfallMt, CmrRisk risk) {}
