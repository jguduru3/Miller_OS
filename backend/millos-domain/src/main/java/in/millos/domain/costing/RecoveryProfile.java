package in.millos.domain.costing;

import java.math.BigDecimal;

/** Expected output fractions of one MT of this paddy, with realisation prices in rupees per MT. */
public record RecoveryProfile(BigDecimal headRiceFraction, BigDecimal headRicePrice, BigDecimal brokenFraction, BigDecimal brokenPrice,
                              BigDecimal branFraction, BigDecimal branPrice, BigDecimal huskFraction, BigDecimal huskPrice) {}
