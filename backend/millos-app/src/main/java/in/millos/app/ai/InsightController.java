package in.millos.app.ai;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/insights")
public class InsightController {
  private final InsightService insights;
  public InsightController(InsightService insights) { this.insights = insights; }

  @PostMapping("/cmr-risk") @PreAuthorize("@perm.can('CMR','VIEW')")
  public List<PredictionPort.Prediction> cmrRisk() throws Exception { return insights.cmrRisk(); }
}
