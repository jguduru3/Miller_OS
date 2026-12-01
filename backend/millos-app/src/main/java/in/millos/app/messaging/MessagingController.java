package in.millos.app.messaging;

import in.millos.app.messaging.MessagingService.ConfigRequest;
import in.millos.app.reports.ReportsService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Messaging settings (the key is write-only) and sending; the owner sets it up, owner and mill manager send. */
@RestController
@RequestMapping("/api/v1/messaging")
public class MessagingController {
  private final MessagingService m;
  private final ReportsService reports;
  public MessagingController(MessagingService m, ReportsService reports) { this.m = m; this.reports = reports; }

  @GetMapping("/config") @PreAuthorize("@perm.can('SETTINGS','VIEW') or @perm.can('REPORTS','VIEW')")
  public Map<String, Object> config() { return m.config(); }

  @PutMapping("/config") @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> save(@RequestBody ConfigRequest r, Authentication who) { return m.save(r, who); }

  @PostMapping("/test") @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public List<Map<String, Object>> test(Authentication who) { return m.sendTest(who); }

  @PostMapping("/plants/{plantId}/daily") @PreAuthorize("@perm.can('REPORTS','VIEW')")
  public List<Map<String, Object>> daily(@PathVariable UUID plantId, Authentication who) {
    return m.sendDaily(plantId, p -> reports.daily(p, LocalDate.now(ZoneId.of("Asia/Kolkata"))).text(), who.getName());
  }

  @GetMapping("/log") @PreAuthorize("@perm.can('SETTINGS','VIEW') or @perm.can('REPORTS','VIEW')")
  public List<Map<String, Object>> log() { return m.log(); }
}
