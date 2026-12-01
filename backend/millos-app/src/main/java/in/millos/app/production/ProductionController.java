package in.millos.app.production;

import in.millos.app.production.ProductionService.IssueRequest;
import in.millos.app.production.ProductionService.LotView;
import in.millos.app.production.ProductionService.OpenLotRequest;
import in.millos.app.production.ProductionService.OutputRequest;
import in.millos.app.production.ProductionService.ReasonRequest;
import in.millos.app.production.ProductionService.ReverseRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Production lots: open, issue material in, record fractions out, close with mass balance, approved corrections. */
@RestController
@RequestMapping("/api/v1/production")
public class ProductionController {
  private final ProductionService production;
  public ProductionController(ProductionService production) { this.production = production; }

  public record OpenBody(@NotNull UUID plantId, @NotBlank String kind, String variety, @Positive BigDecimal plannedMt, String machine) {}
  public record IssueBody(@NotBlank String location, @NotBlank String item, @NotNull @Positive BigDecimal kg, UUID sourceLotId) {}
  public record OutputBody(@NotBlank String fraction, @NotNull @Positive BigDecimal kg, String location) {}
  public record ReverseBody(@NotNull Long movementId, @NotBlank String reason) {}
  public record ReasonBody(String reason) {}

  @PostMapping("/lots") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('PRODUCTION','CREATE')")
  public LotView open(@Valid @RequestBody OpenBody b, Authentication who) {
    return production.open(new OpenLotRequest(b.plantId(), b.kind(), b.variety(), b.plannedMt(), b.machine()), who);
  }

  @GetMapping("/plants/{plantId}/lots") @PreAuthorize("@perm.can('PRODUCTION','VIEW')")
  public List<Map<String, Object>> list(@PathVariable UUID plantId, @RequestParam(required = false) String status) { return production.list(plantId, status); }

  @GetMapping("/lots/{id}") @PreAuthorize("@perm.can('PRODUCTION','VIEW')")
  public Map<String, Object> detail(@PathVariable UUID id) { return production.detail(id); }

  @PostMapping("/lots/{id}/inputs") @PreAuthorize("@perm.can('PRODUCTION','CREATE')")
  public LotView issue(@PathVariable UUID id, @Valid @RequestBody IssueBody b, Authentication who) {
    return production.issue(id, new IssueRequest(b.location(), b.item(), b.kg(), b.sourceLotId()), who);
  }

  @PostMapping("/lots/{id}/outputs") @PreAuthorize("@perm.can('PRODUCTION','CREATE')")
  public LotView output(@PathVariable UUID id, @Valid @RequestBody OutputBody b, Authentication who) {
    return production.output(id, new OutputRequest(b.fraction(), b.kg(), b.location()), who);
  }

  @PostMapping("/lots/{id}/reversals") @PreAuthorize("@perm.can('PRODUCTION','APPROVE')")
  public LotView reverse(@PathVariable UUID id, @Valid @RequestBody ReverseBody b, Authentication who) {
    return production.reverse(id, new ReverseRequest(b.movementId(), b.reason()), who);
  }

  @PostMapping("/lots/{id}/close") @PreAuthorize("@perm.can('PRODUCTION','CREATE')")
  public LotView close(@PathVariable UUID id, @RequestBody(required = false) ReasonBody b, Authentication who) {
    return production.close(id, new ReasonRequest(b == null ? null : b.reason()), who);
  }

  @PostMapping("/lots/{id}/reopen") @PreAuthorize("@perm.can('PRODUCTION','APPROVE')")
  public LotView reopen(@PathVariable UUID id, @RequestBody(required = false) ReasonBody b, Authentication who) {
    return production.reopen(id, new ReasonRequest(b == null ? null : b.reason()), who);
  }
}
