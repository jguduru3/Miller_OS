package in.millos.app.audit;

import in.millos.app.audit.AuditViewService.Query;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** The audit trail, read-only: owner and the mill's CA. */
@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {
  private final AuditViewService a;
  public AuditController(AuditViewService a) { this.a = a; }

  @GetMapping @PreAuthorize("@perm.can('AUDIT','VIEW')")
  public Map<String, Object> entries(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                                     @RequestParam(required = false) String actor, @RequestParam(required = false) String action,
                                     @RequestParam(required = false) String text, @RequestParam(required = false) Long beforeSeq,
                                     @RequestParam(required = false) Integer limit) {
    return a.entries(new Query(from, to, actor, action, text, beforeSeq, limit));
  }

  @GetMapping("/verify") @PreAuthorize("@perm.can('AUDIT','VIEW')")
  public Map<String, Object> verify() { return a.verify(); }

  @GetMapping("/kinds") @PreAuthorize("@perm.can('AUDIT','VIEW')")
  public List<Map<String, Object>> kinds() { return a.kinds(); }
}
