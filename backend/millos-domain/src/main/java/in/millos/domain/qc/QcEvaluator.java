package in.millos.domain.qc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Judges a sample against a specification. The verdict is computed here, never entered by a person. */
public final class QcEvaluator {
  private QcEvaluator() {}

  public static QcResult evaluate(QcSpec spec, Map<String, BigDecimal> results) {
    if (results == null || results.isEmpty()) throw new QcRuleViolation("Enter the measured results");
    for (var e : results.entrySet()) {
      if (e.getValue() == null) throw new QcRuleViolation("Result for " + e.getKey() + " is empty");
      if (e.getValue().signum() < 0) throw new QcRuleViolation("Result for " + e.getKey() + " cannot be negative");
      if (e.getKey().endsWith("Pct") && e.getValue().compareTo(BigDecimal.valueOf(100)) > 0) throw new QcRuleViolation("Result for " + e.getKey() + " is a percentage and cannot exceed 100");
    }
    TreeSet<String> missing = new TreeSet<>(spec.required());
    missing.removeAll(results.keySet());
    if (!missing.isEmpty()) throw new QcRuleViolation("Specification " + spec.code() + " needs " + String.join(", ", missing) + " to be measured");
    List<Breach> breaches = new ArrayList<>();
    Verdict v = Verdict.PASS;
    for (Limit l : spec.limits()) {
      BigDecimal x = results.get(l.parameter());
      if (x == null || l.within(x)) continue;
      breaches.add(new Breach(l.parameter(), x, l.min(), l.max(), l.severity()));
      if (l.severity() == Verdict.FAIL) v = Verdict.FAIL;
      else if (v == Verdict.PASS) v = Verdict.WATCH;
    }
    return new QcResult(v, breaches);
  }
}
