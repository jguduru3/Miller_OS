package in.millos.app.ai;

import in.millos.domain.cmr.CmrControlTower;
import in.millos.domain.cmr.CmrObligation;
import in.millos.domain.cmr.CmrPosition;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Default model: transparent rules from the tested domain, so the AI pipeline (features, predictions, feedback) works from day one. */
@Component
@ConditionalOnProperty(name = "millos.ai.provider", havingValue = "rules", matchIfMissing = true)
public class RulesPredictionAdapter implements PredictionPort {
  @Override
  public Prediction predict(String model, Map<String, Object> f) {
    if (!"cmr-risk".equals(model)) throw new IllegalArgumentException("Unknown model " + model);
    CmrPosition p = new CmrControlTower().assess(new CmrObligation(dec(f, "paddyReceivedMt"), dec(f, "outturnPct"), dec(f, "deliveredAcceptedMt"),
        LocalDate.parse(f.get("deadline").toString()), dec(f, "riceCapacityMtPerDay")), LocalDate.parse(f.get("today").toString()));
    return new Prediction(model, "rules-1", Map.of("risk", p.risk().name(), "projectedShortfallMt", p.projectedShortfallMt(), "requiredPaceMtPerDay", p.requiredPaceMtPerDay()),
        1.0, Map.of("method", "capacity x days vs balance", "balanceMt", p.balanceMt(), "daysLeft", p.daysLeft()));
  }

  private static BigDecimal dec(Map<String, Object> f, String k) { return new BigDecimal(f.get(k).toString()); }
}
