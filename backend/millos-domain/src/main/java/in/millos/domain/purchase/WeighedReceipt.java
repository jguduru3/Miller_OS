package in.millos.domain.purchase;

import java.math.BigDecimal;

/** A gate token after both weighments and quality: the input to billing. Weights in MT, rate in rupees per quintal. */
public record WeighedReceipt(PurchaseType type, BigDecimal grossMt, BigDecimal tareMt, int bags, BigDecimal moisturePct,
                             BigDecimal foreignMatterPct, BigDecimal ratePerQuintal, BigDecimal advanceOutstanding) {}
