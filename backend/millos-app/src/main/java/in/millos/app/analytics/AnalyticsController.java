package in.millos.app.analytics;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/analytics/plants/{plantId}")
public class AnalyticsController {
  private final AnalyticsService a;
  public AnalyticsController(AnalyticsService a) { this.a = a; }

  @GetMapping("/trends") @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public List<Map<String, Object>> trends(@PathVariable UUID plantId, @RequestParam(defaultValue = "26") int weeks) { return a.trends(plantId, weeks); }

  @GetMapping("/forecast") @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public Map<String, Object> forecast(@PathVariable UUID plantId) { return a.forecast(plantId); }

  @GetMapping("/performance") @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public Map<String, Object> performance(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) { return a.performance(plantId, from, to); }
}
