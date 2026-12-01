package in.millos.app.production;

import in.millos.app.production.PlanService.PlanRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/production")
public class PlanController {
  private final PlanService s;
  public PlanController(PlanService s) { this.s = s; }

  @GetMapping("/plants/{plantId}/plans") @PreAuthorize("@perm.can('PRODUCTION','VIEW')")
  public List<Map<String, Object>> plans(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) { return s.plans(plantId, from, to); }

  @PutMapping("/plans") @PreAuthorize("@perm.can('PRODUCTION','CREATE')")
  public Map<String, Object> save(@RequestBody PlanRequest r, Authentication who) { return s.save(r, who); }

  @DeleteMapping("/plans/{id}") @PreAuthorize("@perm.can('PRODUCTION','CREATE')")
  public void delete(@PathVariable UUID id, Authentication who) { s.delete(id, who); }
}
