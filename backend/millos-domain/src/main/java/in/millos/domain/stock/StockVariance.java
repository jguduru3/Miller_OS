package in.millos.domain.stock;

import java.math.BigDecimal;

public record StockVariance(BigDecimal bookMt, BigDecimal physicalMt, BigDecimal varianceMt, BigDecimal variancePct, BigDecimal varianceValue, boolean needsOwnerApproval) {}
