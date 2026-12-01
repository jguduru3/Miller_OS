package in.millos.app.energy;

import in.millos.app.energy.EnergyService.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Energy meters, daily readings, and the analysis (units, kWh per tonne, cost, unusual days). */
@RestController
@RequestMapping("/api/v1/energy")
public class EnergyController {
  private final EnergyService e;
  public EnergyController(EnergyService e) { this.e = e; }

  @GetMapping("/plants/{plantId}/meters") @PreAuthorize("@perm.can('ENERGY','VIEW')")
  public List<Map<String, Object>> meters(@PathVariable UUID plantId) { return e.meters(plantId); }

  @PostMapping("/meters") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('ENERGY','APPROVE')")
  public Map<String, Object> add(@RequestBody MeterRequest b, Authentication who) { return e.addMeter(b, who); }

  @PostMapping("/meters/{id}/replace") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('ENERGY','APPROVE')")
  public Map<String, Object> replace(@PathVariable UUID id, @RequestBody ReplaceRequest b, Authentication who) { return e.replace(id, b, who); }

  @PostMapping("/meters/{id}/readings") @PreAuthorize("@perm.can('ENERGY','CREATE')")
  public Map<String, Object> reading(@PathVariable UUID id, @RequestBody ReadingRequest b, Authentication who) { return e.recordReading(id, b, who); }

  @GetMapping("/plants/{plantId}/summary") @PreAuthorize("@perm.can('ENERGY','VIEW')")
  public Map<String, Object> summary(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) { return e.summary(plantId, from, to); }
}
