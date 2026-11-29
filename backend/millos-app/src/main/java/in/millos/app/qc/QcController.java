package in.millos.app.qc;

import in.millos.app.qc.QcService.LimitBody;
import in.millos.app.qc.QcService.ReleaseRequest;
import in.millos.app.qc.QcService.SpecRequest;
import in.millos.app.qc.QcService.TestRequest;
import in.millos.app.qc.QcService.TestView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** QC lab: specifications, lab results with computed verdicts, QC hold and concessions, certificate of analysis. */
@RestController
@RequestMapping("/api/v1/qc")
public class QcController {
  private final QcService qc;
  public QcController(QcService qc) { this.qc = qc; }

  public record SpecBody(@NotBlank String code, String name, String variety, String buyer, @NotEmpty List<LimitBody> limits) {}
  public record TestBody(UUID plantId, UUID lotId, UUID specId, String sampleRef, String shift, @NotEmpty Map<String, BigDecimal> results, UUID retestOfId) {}
  public record ReleaseBody(@NotBlank String reason) {}
  public record ActiveBody(@NotNull Boolean active) {}

  @GetMapping("/specs") @PreAuthorize("@perm.can('QC','VIEW')")
  public List<Map<String, Object>> specs() { return qc.specs(); }

  @PostMapping("/specs") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('QC','APPROVE')")
  public Map<String, Object> createSpec(@Valid @RequestBody SpecBody b, Authentication who) { return qc.createSpec(new SpecRequest(b.code(), b.name(), b.variety(), b.buyer(), b.limits()), who); }

  @PutMapping("/specs/{id}") @PreAuthorize("@perm.can('QC','APPROVE')")
  public Map<String, Object> updateSpec(@PathVariable UUID id, @Valid @RequestBody SpecBody b, Authentication who) {
    return qc.updateSpec(id, new SpecRequest(b.code(), b.name(), b.variety(), b.buyer(), b.limits()), who);
  }

  @PostMapping("/specs/{id}/active") @PreAuthorize("@perm.can('QC','APPROVE')")
  public Map<String, Object> active(@PathVariable UUID id, @Valid @RequestBody ActiveBody b, Authentication who) { return qc.setActive(id, b.active(), who); }

  @PostMapping("/tests") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('QC','CREATE')")
  public TestView record(@Valid @RequestBody TestBody b, Authentication who) {
    return qc.record(new TestRequest(b.plantId(), b.lotId(), b.specId(), b.sampleRef(), b.shift(), b.results(), b.retestOfId()), who);
  }

  @GetMapping("/plants/{plantId}/tests") @PreAuthorize("@perm.can('QC','VIEW')")
  public List<Map<String, Object>> tests(@PathVariable UUID plantId, @RequestParam(required = false) UUID lotId, @RequestParam(required = false) String verdict) {
    return qc.tests(plantId, lotId, verdict);
  }

  @GetMapping("/tests/{id}/certificate") @PreAuthorize("@perm.can('QC','VIEW') or @perm.can('SALES','VIEW')")
  public Map<String, Object> certificate(@PathVariable UUID id) { return qc.certificate(id); }

  @GetMapping("/lots/{lotId}/status") @PreAuthorize("@perm.can('QC','VIEW') or @perm.can('PRODUCTION','VIEW') or @perm.can('SALES','VIEW')")
  public Map<String, Object> lotStatus(@PathVariable UUID lotId) { return qc.lotStatus(lotId); }

  @PostMapping("/lots/{lotId}/release") @PreAuthorize("@perm.can('QC','APPROVE')")
  public Map<String, Object> release(@PathVariable UUID lotId, @Valid @RequestBody ReleaseBody b, Authentication who) { return qc.release(lotId, new ReleaseRequest(b.reason()), who); }
}
