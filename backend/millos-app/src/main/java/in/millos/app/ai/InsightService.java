package in.millos.app.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.cmr.CmrService;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds point-in-time features, asks the configured model, and stores the prediction for later feedback and retraining. */
@Service
public class InsightService {
  private final CmrService cmr;
  private final PredictionPort model;
  private final JdbcClient jdbc;
  private final ObjectMapper json;
  private final Clock clock;

  public InsightService(CmrService cmr, PredictionPort model, JdbcClient jdbc, ObjectMapper json, Clock clock) {
    this.cmr = cmr; this.model = model; this.jdbc = jdbc; this.json = json; this.clock = clock;
  }

  @Transactional
  public List<PredictionPort.Prediction> cmrRisk() throws Exception {
    List<PredictionPort.Prediction> out = new ArrayList<>();
    for (CmrService.AgreementRisk a : cmr.controlTower()) {
      Map<String, Object> f = new LinkedHashMap<>();
      f.put("paddyReceivedMt", a.obligation().paddyReceivedMt());
      f.put("outturnPct", a.obligation().outturnPct());
      f.put("deliveredAcceptedMt", a.obligation().deliveredAcceptedMt());
      f.put("deadline", a.obligation().deadline());
      f.put("riceCapacityMtPerDay", a.obligation().riceCapacityMtPerDay());
      f.put("today", LocalDate.now(clock));
      jdbc.sql("insert into ai_feature_snapshot(tenant_id, subject_type, subject_ref, feature_set, features, as_of) values (current_tenant(), 'cmr_agreement', ?, 'cmr-risk-v1', ?::jsonb, now())")
          .params(a.agreementId().toString(), json.writeValueAsString(f)).update();
      PredictionPort.Prediction p = model.predict("cmr-risk", f);
      jdbc.sql("insert into ai_prediction(tenant_id, model, model_version, subject_type, subject_ref, prediction, confidence, explanation) values (current_tenant(), ?, ?, 'cmr_agreement', ?, ?::jsonb, ?, ?::jsonb)")
          .params(p.model(), p.modelVersion(), a.agreementId().toString(), json.writeValueAsString(p.output()), p.confidence(), json.writeValueAsString(p.explanation())).update();
      out.add(p);
    }
    return out;
  }
}
