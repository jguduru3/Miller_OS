package in.millos.domain.purchase;

import java.math.BigDecimal;

public record PurchaseBill(BigDecimal netWeightMt, BigDecimal bagWeightMt, BigDecimal moistureDeductionPct, BigDecimal foreignMatterDeductionPct,
                           BigDecimal payableQuintals, BigDecimal paddyValue, BigDecimal advanceAdjusted, BigDecimal hamali,
                           BigDecimal brokerCommission, BigDecimal netPayableToSeller, BigDecimal landedCostPerQuintal, boolean custodyStock) {}
