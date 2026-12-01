package in.millos.app.maintenance;

import in.millos.app.maintenance.MaintenanceService.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Machines, upkeep and breakdowns. Production staff may report a breakdown; the register and schedules are approvers'. */
@RestController
@RequestMapping("/api/v1/maintenance")
public class MaintenanceController {
  private final MaintenanceService m;
  public MaintenanceController(MaintenanceService m) { this.m = m; }

  public record ReadingBody(BigDecimal hours) {}
  public record ReasonBody(String reason) {}

  @GetMapping("/plants/{plantId}/machines") @PreAuthorize("@perm.can('MAINTENANCE','VIEW') or @perm.can('PRODUCTION','VIEW')")
  public List<Map<String, Object>> machines(@PathVariable UUID plantId) { return m.machines(plantId); }

  @PostMapping("/machines") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('MAINTENANCE','APPROVE')")
  public Map<String, Object> createMachine(@RequestBody MachineRequest b, Authentication who) { return m.createMachine(b, who); }

  @PostMapping("/machines/{id}/retire") @PreAuthorize("@perm.can('MAINTENANCE','APPROVE')")
  public Map<String, Object> retire(@PathVariable UUID id, @RequestBody ReasonBody b, Authentication who) { return m.retire(id, b.reason(), who); }

  @PostMapping("/machines/{id}/readings") @PreAuthorize("@perm.can('MAINTENANCE','CREATE') or @perm.can('PRODUCTION','CREATE')")
  public Map<String, Object> reading(@PathVariable UUID id, @RequestBody ReadingBody b, Authentication who) { return m.recordReading(id, b.hours(), who); }

  @GetMapping("/machines/{id}/history") @PreAuthorize("@perm.can('MAINTENANCE','VIEW')")
  public List<Map<String, Object>> history(@PathVariable UUID id) { return m.history(id); }

  @PostMapping("/machines/{id}/tasks") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('MAINTENANCE','APPROVE')")
  public Map<String, Object> addTask(@PathVariable UUID id, @RequestBody TaskRequest b, Authentication who) { return m.addTask(id, b, who); }

  @GetMapping("/plants/{plantId}/tasks") @PreAuthorize("@perm.can('MAINTENANCE','VIEW')")
  public List<Map<String, Object>> tasks(@PathVariable UUID plantId) { return m.tasks(plantId); }

  @PostMapping("/tasks/{id}/done") @PreAuthorize("@perm.can('MAINTENANCE','CREATE')")
  public Map<String, Object> done(@PathVariable UUID id, @RequestBody DoneRequest b, Authentication who) { return m.complete(id, b, who); }

  @PostMapping("/breakdowns") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('MAINTENANCE','CREATE') or @perm.can('PRODUCTION','CREATE')")
  public Map<String, Object> report(@RequestBody BreakdownRequest b, Authentication who) { return m.report(b, who); }

  @PostMapping("/breakdowns/{id}/close") @PreAuthorize("@perm.can('MAINTENANCE','CREATE')")
  public Map<String, Object> close(@PathVariable UUID id, @RequestBody CloseRequest b, Authentication who) { return m.close(id, b, who); }

  @GetMapping("/plants/{plantId}/breakdowns") @PreAuthorize("@perm.can('MAINTENANCE','VIEW') or @perm.can('PRODUCTION','VIEW')")
  public Map<String, Object> breakdowns(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) { return m.breakdowns(plantId, from, to); }
}
