package in.millos.domain.qc;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A quality specification (for a variety, a buyer or the mill's own standard): a set of limits, one per parameter and severity. */
public record QcSpec(String code, List<Limit> limits) {
  public QcSpec {
    if (code == null || code.isBlank()) throw new QcRuleViolation("A specification needs a code");
    if (limits == null || limits.isEmpty()) throw new QcRuleViolation("Specification " + code + " has no limits");
    Set<String> seen = new HashSet<>();
    for (Limit l : limits) if (!seen.add(l.parameter() + "/" + l.severity())) throw new QcRuleViolation("Specification " + code + " repeats the " + l.severity() + " limit for " + l.parameter());
    limits = List.copyOf(limits);
  }

  /** Parameters with a FAIL limit must be measured: a sample cannot pass on what nobody tested. */
  public Set<String> required() {
    Set<String> r = new HashSet<>();
    for (Limit l : limits) if (l.severity() == Verdict.FAIL) r.add(l.parameter());
    return r;
  }
}
