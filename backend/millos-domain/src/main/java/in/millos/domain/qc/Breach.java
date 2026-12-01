package in.millos.domain.qc;

import java.math.BigDecimal;

public record Breach(String parameter, BigDecimal value, BigDecimal min, BigDecimal max, Verdict severity) {}
