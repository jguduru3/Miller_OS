package in.millos.app.stock;

import in.millos.app.stock.InventoryService.CountRequest;
import in.millos.app.stock.InventoryService.CountResult;
import in.millos.app.stock.InventoryService.DecisionRequest;
import in.millos.app.stock.InventoryService.LocationRequest;
import in.millos.app.stock.InventoryService.ReorderRequest;
import in.millos.app.stock.InventoryService.TransferRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Godowns and stock: balance, locations, transfers, physical counts with approval, ageing, minimum levels, movements. */
@RestController
@RequestMapping("/api/v1/stock")
public class StockController {
  private final JdbcClient jdbc;
  private final InventoryService inventory;

  public StockController(JdbcClient jdbc, InventoryService inventory) { this.jdbc = jdbc; this.inventory = inventory; }

  public record CountBody(@NotNull UUID plantId, @NotBlank String location, @NotBlank String item, @NotNull @PositiveOrZero BigDecimal physicalMt, @NotNull BigDecimal ratePerQuintal) {}
  public record LocationBody(@NotNull UUID plantId, @NotBlank String code, String kind, BigDecimal capacityMt, Boolean active) {}
  public record TransferBody(@NotNull UUID plantId, @NotBlank String from, @NotBlank String to, @NotBlank String item, @NotNull @Positive BigDecimal qtyMt, Integer bags) {}
  public record DecisionBody(@NotNull Boolean approve, String reason) {}
  public record MinimumBody(@NotNull UUID plantId, @NotBlank String item, @NotNull @PositiveOrZero BigDecimal minMt) {}

  @GetMapping("/plants/{plantId}/balance") @PreAuthorize("@perm.can('INVENTORY','VIEW')") @Transactional(readOnly = true)
  public List<Map<String, Object>> balance(@PathVariable UUID plantId) {
    return jdbc.sql("select location, item, qty_mt, bags, last_movement_at from stock_balance where plant_id = ? and qty_mt <> 0 order by location, item").param(plantId).query().listOfRows();
  }

  @GetMapping("/plants/{plantId}/locations") @PreAuthorize("@perm.can('INVENTORY','VIEW') or @perm.can('SALES','CREATE')")  // sales choose where returned goods go
  public List<Map<String, Object>> locations(@PathVariable UUID plantId) { return inventory.locations(plantId); }

  @PostMapping("/locations") @PreAuthorize("@perm.can('INVENTORY','APPROVE')")
  public Map<String, Object> saveLocation(@Valid @RequestBody LocationBody b, Authentication who) {
    return inventory.saveLocation(new LocationRequest(b.plantId(), b.code(), b.kind(), b.capacityMt(), b.active()), who);
  }

  @PostMapping("/transfers") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('INVENTORY','CREATE')")
  public Map<String, Object> transfer(@Valid @RequestBody TransferBody b, Authentication who) {
    return inventory.transfer(new TransferRequest(b.plantId(), b.from(), b.to(), b.item(), b.qtyMt(), b.bags()), who);
  }

  /** Records a physical count: posts the correction within tolerance, otherwise waits for the owner or mill manager. */
  @PostMapping("/counts") @PreAuthorize("@perm.can('INVENTORY','CREATE')")
  public CountResult count(@Valid @RequestBody CountBody b, Authentication who) {
    return inventory.count(new CountRequest(b.plantId(), b.location(), b.item(), b.physicalMt(), b.ratePerQuintal()), who);
  }

  @GetMapping("/plants/{plantId}/counts") @PreAuthorize("@perm.can('INVENTORY','VIEW')")
  public List<Map<String, Object>> counts(@PathVariable UUID plantId, @RequestParam(required = false) String status) { return inventory.counts(plantId, status); }

  @PostMapping("/counts/{id}/decision") @PreAuthorize("@perm.can('INVENTORY','APPROVE')")
  public Map<String, Object> decide(@PathVariable UUID id, @Valid @RequestBody DecisionBody b, Authentication who) {
    return inventory.decide(id, new DecisionRequest(b.approve(), b.reason()), who);
  }

  @GetMapping("/plants/{plantId}/ageing") @PreAuthorize("@perm.can('INVENTORY','VIEW')")
  public List<Map<String, Object>> ageing(@PathVariable UUID plantId) { return inventory.ageing(plantId); }

  @GetMapping("/plants/{plantId}/minimums") @PreAuthorize("@perm.can('INVENTORY','VIEW')")
  public List<Map<String, Object>> minimums(@PathVariable UUID plantId) { return inventory.minimums(plantId); }

  @PostMapping("/minimums") @PreAuthorize("@perm.can('INVENTORY','APPROVE')")
  public Map<String, Object> setMinimum(@Valid @RequestBody MinimumBody b, Authentication who) { return inventory.setMinimum(new ReorderRequest(b.plantId(), b.item(), b.minMt()), who); }

  @GetMapping("/plants/{plantId}/movements") @PreAuthorize("@perm.can('INVENTORY','VIEW')")
  public List<Map<String, Object>> movements(@PathVariable UUID plantId, @RequestParam(required = false) String location, @RequestParam(required = false) String item) {
    return inventory.movements(plantId, location, item);
  }
}
