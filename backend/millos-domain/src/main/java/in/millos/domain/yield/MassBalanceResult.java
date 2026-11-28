package in.millos.domain.yield;

import java.math.BigDecimal;

public record MassBalanceResult(BigDecimal headRiceYieldPct, BigDecimal totalRiceOutturnPct, BigDecimal unaccountedKg, BigDecimal unaccountedPct, boolean exception) {}
