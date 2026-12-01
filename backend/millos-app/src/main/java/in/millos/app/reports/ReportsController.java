package in.millos.app.reports;

import in.millos.domain.reports.Alert;
import in.millos.domain.reports.DailySummary;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** The owner's view: alerts, the day's summary with a shareable message, and gross margin per milling lot. */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportsController {
  private final ReportsService reports;
  public ReportsController(ReportsService reports) { this.reports = reports; }

  @GetMapping("/plants/{plantId}/alerts") @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public List<Alert> alerts(@PathVariable UUID plantId) { return reports.alerts(plantId); }

  @GetMapping("/plants/{plantId}/daily") @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public Map<String, Object> daily(@PathVariable UUID plantId, @RequestParam(required = false) LocalDate date) {
    DailySummary s = reports.daily(plantId, date == null ? LocalDate.now(ZoneId.of("Asia/Kolkata")) : date);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("summary", s);
    out.put("text", s.text());
    return out;
  }

  /** Margins show costs, so they are for those who see the accounts (owner, mill manager, accountant, CA). */
  @GetMapping("/plants/{plantId}/grade-yield") @PreAuthorize("@perm.can('PRODUCTION','VIEW') or @perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> gradeYield(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
    return reports.gradeYield(plantId, from, to);
  }

  @GetMapping("/plants/{plantId}/lot-margins") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> lotMargins(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
    return reports.lotMargins(plantId, from, to);
  }
}
