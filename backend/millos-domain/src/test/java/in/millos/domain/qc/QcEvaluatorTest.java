package in.millos.domain.qc;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QcEvaluatorTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }

  /** Export basmati: length >= 7.5 mm (fail), broken <= 5% (fail), moisture <= 14% (fail), chalky <= 4% (watch), broken <= 4% (watch). */
  private final QcSpec spec = new QcSpec("BASMATI-EXPORT", List.of(
      new Limit("grainLengthMm", d("7.5"), null, Verdict.FAIL),
      new Limit("brokenPct", null, d("5"), Verdict.FAIL),
      new Limit("brokenPct", null, d("4"), Verdict.WATCH),
      new Limit("moisturePct", null, d("14"), Verdict.FAIL),
      new Limit("chalkyPct", null, d("4"), Verdict.WATCH)));

  @Test
  void withinEveryLimitPasses() {
    QcResult r = QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("7.62"), "brokenPct", d("3.8"), "moisturePct", d("12.9"), "chalkyPct", d("2.1")));
    assertEquals(Verdict.PASS, r.verdict());
    assertTrue(r.breaches().isEmpty());
  }

  @Test
  void onlyWatchLimitsCrossedIsWatch() {
    QcResult r = QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("7.6"), "brokenPct", d("4.6"), "moisturePct", d("13"), "chalkyPct", d("4.2")));
    assertEquals(Verdict.WATCH, r.verdict());
    assertEquals(2, r.breaches().size());
  }

  @Test
  void anyFailLimitCrossedFails() {
    QcResult r = QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("7.4"), "brokenPct", d("3"), "moisturePct", d("13")));
    assertEquals(Verdict.FAIL, r.verdict());
    assertEquals("grainLengthMm", r.breaches().get(0).parameter());
  }

  @Test
  void limitsAreInclusive() {
    assertEquals(Verdict.PASS, QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("7.5"), "brokenPct", d("4"), "moisturePct", d("14"))).verdict());
  }

  @Test
  void aSampleCannotPassOnWhatNobodyMeasured() {
    QcRuleViolation e = assertThrows(QcRuleViolation.class, () -> QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("7.6"))));
    assertTrue(e.getMessage().contains("brokenPct, moisturePct"));
  }

  @Test
  void impossibleResultsAreRefused() {
    assertThrows(QcRuleViolation.class, () -> QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("-1"), "brokenPct", d("3"), "moisturePct", d("13"))));
    assertThrows(QcRuleViolation.class, () -> QcEvaluator.evaluate(spec, Map.of("grainLengthMm", d("7.6"), "brokenPct", d("130"), "moisturePct", d("13"))));
    assertThrows(QcRuleViolation.class, () -> QcEvaluator.evaluate(spec, Map.of()));
  }

  @Test
  void badSpecificationsAreRefused() {
    assertThrows(QcRuleViolation.class, () -> new Limit("broken pct", null, d("5"), Verdict.FAIL));
    assertThrows(QcRuleViolation.class, () -> new Limit("brokenPct", d("6"), d("5"), Verdict.FAIL));
    assertThrows(QcRuleViolation.class, () -> new Limit("brokenPct", null, null, Verdict.FAIL));
    assertThrows(QcRuleViolation.class, () -> new Limit("brokenPct", null, d("5"), Verdict.PASS));
    assertThrows(QcRuleViolation.class, () -> new QcSpec("X", List.of(new Limit("a", null, d("1"), Verdict.FAIL), new Limit("a", null, d("2"), Verdict.FAIL))));
    assertThrows(QcRuleViolation.class, () -> new QcSpec("X", List.of()));
  }

  @Test
  void aFailedLotIsHeldUntilRetestOrConcession() {
    assertEquals(LotQcStatus.State.NOT_TESTED, LotQcStatus.of(null, false));
    assertEquals(LotQcStatus.State.HELD, LotQcStatus.of(Verdict.FAIL, false));
    assertEquals(LotQcStatus.State.RELEASED_UNDER_CONCESSION, LotQcStatus.of(Verdict.FAIL, true));
    assertEquals(LotQcStatus.State.RELEASED, LotQcStatus.of(Verdict.WATCH, false));
  }

  @Test
  void aConcessionNeedsAnApproverWhoDidNotTestAndAReason() {
    assertThrows(QcRuleViolation.class, () -> LotQcStatus.requireConcession(Verdict.PASS, true, "lab", "owner", "Buyer accepted 5.4% broken by email"));
    assertThrows(QcRuleViolation.class, () -> LotQcStatus.requireConcession(Verdict.FAIL, false, "lab", "lab2", "Buyer accepted 5.4% broken by email"));
    assertThrows(QcRuleViolation.class, () -> LotQcStatus.requireConcession(Verdict.FAIL, true, "owner", "owner", "Buyer accepted 5.4% broken by email"));
    assertThrows(QcRuleViolation.class, () -> LotQcStatus.requireConcession(Verdict.FAIL, true, "lab", "owner", "ok"));
    LotQcStatus.requireConcession(Verdict.FAIL, true, "lab", "owner", "Buyer accepted 5.4% broken by email on 28 Nov");
  }
}
