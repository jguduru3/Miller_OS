package in.millos.domain.purchase;

import java.math.BigDecimal;

/** Tenant-configurable purchase rules (mandi norms and contracts). */
public record PurchaseSettings(BigDecimal moistureStandardPct, BigDecimal moistureRejectPct, BigDecimal foreignMatterStandardPct,
                               BigDecimal bagWeightKg, BigDecimal hamaliPerBag, HamaliBorneBy hamaliBorneBy, BigDecimal brokerCommissionPct) {}
