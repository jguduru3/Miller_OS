package in.millos.app.gst;

import in.millos.app.gst.GstReturnsService.FilingRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** GST returns for a month: the report with checks, the offline-tool JSON, and filings recorded with their ARN. */
@RestController
@RequestMapping("/api/v1/gst")
public class GstReturnsController {
  private final GstReturnsService g;
  public GstReturnsController(GstReturnsService g) { this.g = g; }

  @GetMapping("/returns") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> returns(@RequestParam String period) { return g.view(period); }

  @GetMapping("/returns/portal-json") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> portalJson(@RequestParam String period) { return g.portalJson(period); }

  @PostMapping("/filings") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('ACCOUNTS','CREATE')")
  public Map<String, Object> file(@RequestBody FilingRequest b, Authentication who) { return g.recordFiling(b, who); }
}
