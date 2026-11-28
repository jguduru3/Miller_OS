package in.millos.domain.costing;

import java.math.BigDecimal;

public record PaddyContribution(BigDecimal recoverableValue, BigDecimal contribution, BigDecimal contributionPerMt) {}
