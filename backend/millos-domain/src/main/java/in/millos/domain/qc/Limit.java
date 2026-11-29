package in.millos.domain.qc;

import java.math.BigDecimal;

/** One parameter's acceptable range. Crossing a FAIL limit fails the sample; crossing a WATCH limit only flags it. */
public record Limit(String parameter, BigDecimal min, BigDecimal max, Verdict severity) {
  public Limit {
    if (parameter == null || !parameter.matches("[a-zA-Z][a-zA-Z0-9]{0,39}")) throw new QcRuleViolation("Parameter names are letters and digits, starting with a letter");
    if (min == null && max == null) throw new QcRuleViolation("Limit for " + parameter + " needs a minimum, a maximum or both");
    if (min != null && max != null && min.compareTo(max) > 0) throw new QcRuleViolation("Limit for " + parameter + ": minimum is above maximum");
    if (severity == null || severity == Verdict.PASS) throw new QcRuleViolation("Limit for " + parameter + " must be FAIL or WATCH");
  }

  public boolean within(BigDecimal v) { return (min == null || v.compareTo(min) >= 0) && (max == null || v.compareTo(max) <= 0); }
}
