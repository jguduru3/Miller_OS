package in.millos.app.dashboard;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {
  private final DashboardService dashboard;
  public DashboardController(DashboardService dashboard) { this.dashboard = dashboard; }

  @GetMapping @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public DashboardService.Summary summary(@RequestParam UUID plantId, @RequestParam(defaultValue = "30") int days) {
    if (days < 1 || days > 366) throw new IllegalArgumentException("days must be between 1 and 366");
    return dashboard.summary(plantId, days);
  }
}
