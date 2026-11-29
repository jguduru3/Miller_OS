package in.millos.app.gate;

import in.millos.domain.purchase.PurchaseBill;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/gate")
public class GateController {
  private final GateService gate;
  public GateController(GateService gate) { this.gate = gate; }

  @PostMapping("/tokens") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('GATE','CREATE')")
  public TokenView open(@Valid @RequestBody OpenTokenRequest r, Authentication who) { return gate.open(r, who); }

  @PostMapping("/tokens/{id}/send-to-quality") @PreAuthorize("@perm.can('GATE','CREATE')")
  public TokenView sendToQuality(@PathVariable UUID id, Authentication who) { return gate.sendToQuality(id, who); }

  @PostMapping("/tokens/{id}/quality") @PreAuthorize("@perm.can('GATE','CREATE') or @perm.can('QC','CREATE')")
  public TokenView quality(@PathVariable UUID id, @Valid @RequestBody QualityRequest r, Authentication who) { return gate.acceptQuality(id, r, who); }

  @PostMapping("/tokens/{id}/reject") @PreAuthorize("@perm.can('GATE','CREATE') or @perm.can('QC','CREATE')")
  public TokenView reject(@PathVariable UUID id, @Valid @RequestBody RejectRequest r, Authentication who) { return gate.reject(id, r, who); }

  @PostMapping("/tokens/{id}/weighments") @PreAuthorize("@perm.can('GATE','CREATE')")
  public TokenView weigh(@PathVariable UUID id, @Valid @RequestBody WeighmentRequest r,
                         @RequestHeader(value = "Idempotency-Key", required = false) String key, Authentication who) { return gate.weigh(id, r, key, who); }

  @PostMapping("/tokens/{id}/unload") @PreAuthorize("@perm.can('GATE','CREATE') or @perm.can('INVENTORY','CREATE')")
  public TokenView unload(@PathVariable UUID id, @Valid @RequestBody UnloadRequest r, Authentication who) { return gate.unload(id, r, who); }

  @PostMapping("/tokens/{id}/bill") @PreAuthorize("@perm.can('PURCHASE','CREATE')")
  public PurchaseBill bill(@PathVariable UUID id, @Valid @RequestBody BillRequest r, Authentication who) { return gate.bill(id, r, who); }

  @PostMapping("/tokens/{id}/approve-manual-weight") @PreAuthorize("@perm.can('GATE','APPROVE')")
  public TokenView approveManual(@PathVariable UUID id, @RequestBody(required = false) ApproveRequest r, Authentication who) { return gate.approveManualWeight(id, r, who); }

  @PostMapping("/tokens/{id}/cancel") @PreAuthorize("@perm.can('GATE','CANCEL')")
  public TokenView cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest r, Authentication who) { return gate.cancel(id, r, who); }

  @PostMapping("/tokens/{id}/exit") @PreAuthorize("@perm.can('GATE','CREATE')")
  public TokenView exit(@PathVariable UUID id, Authentication who) { return gate.exit(id, who); }

  @GetMapping("/tokens/{id}") @PreAuthorize("@perm.can('GATE','VIEW')")
  public java.util.Map<String, Object> detail(@PathVariable UUID id) { return gate.detail(id); }

  @GetMapping("/plants/{plantId}/board") @PreAuthorize("@perm.can('GATE','VIEW')")
  public List<BoardCard> board(@PathVariable UUID plantId) { return gate.board(plantId); }
}
