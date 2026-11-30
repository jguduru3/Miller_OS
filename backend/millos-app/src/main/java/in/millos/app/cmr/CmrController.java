package in.millos.app.cmr;

import in.millos.app.cmr.CmrService.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** CMR: agreements, positions, deliveries to the depot and the depot's results. */
@RestController
@RequestMapping("/api/v1/cmr")
public class CmrController {
  private final CmrService cmr;
  public CmrController(CmrService cmr) { this.cmr = cmr; }

  public record ReasonBody(String reason) {}

  @GetMapping("/control-tower") @PreAuthorize("@perm.can('CMR','VIEW')")
  public List<AgreementRisk> controlTower() { return cmr.controlTower(); }

  /** Open agreements for choosing at the gate and in dispatch; everything else for the CMR screen. */
  @GetMapping("/agreements") @PreAuthorize("@perm.can('CMR','VIEW') or @perm.can('GATE','VIEW') or @perm.can('INVENTORY','VIEW')")
  public List<Map<String, Object>> agreements() { return cmr.agreements(); }

  @PostMapping("/agreements") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('CMR','APPROVE')")
  public Map<String, Object> create(@RequestBody AgreementRequest b, Authentication who) { return cmr.createAgreement(b, who); }

  @PostMapping("/agreements/{id}/close") @PreAuthorize("@perm.can('CMR','APPROVE')")
  public Map<String, Object> close(@PathVariable UUID id, @RequestBody(required = false) ReasonBody b, Authentication who) { return cmr.closeAgreement(id, b == null ? null : b.reason(), who); }

  @GetMapping("/agreements/{id}/deliveries") @PreAuthorize("@perm.can('CMR','VIEW') or @perm.can('INVENTORY','VIEW')")
  public List<Map<String, Object>> deliveries(@PathVariable UUID id) { return cmr.deliveries(id); }

  @PostMapping("/deliveries") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('CMR','CREATE') or @perm.can('INVENTORY','CREATE')")
  public Map<String, Object> deliver(@RequestBody DeliveryRequest b, Authentication who) { return cmr.deliver(b, who); }

  @PostMapping("/deliveries/{id}/result") @PreAuthorize("@perm.can('CMR','CREATE') or @perm.can('INVENTORY','CREATE')")
  public Map<String, Object> result(@PathVariable UUID id, @RequestBody ResultRequest b, Authentication who) { return cmr.recordResult(id, b, who); }
}
