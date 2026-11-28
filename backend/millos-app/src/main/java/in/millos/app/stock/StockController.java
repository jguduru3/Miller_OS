package in.millos.app.stock;

import in.millos.app.audit.AuditService;
import in.millos.domain.stock.StockMovements;
import in.millos.domain.stock.StockReconciliation;
import in.millos.domain.stock.StockVariance;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Book stock from the append-only ledger; physical counts reconciled and valued with the tested domain engine. */
@RestController
@RequestMapping("/api/v1/stock")
public class StockController {
  private static final BigDecimal APPROVAL_THRESHOLD_PCT = new BigDecimal("0.5");
  private final JdbcClient jdbc;
  private final AuditService audit;

  public StockController(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  @GetMapping("/plants/{plantId}/balance") @PreAuthorize("@perm.can('INVENTORY','VIEW')") @Transactional(readOnly = true)
  public List<Map<String, Object>> balance(@PathVariable UUID plantId) {
    return jdbc.sql("select location, item, qty_mt, bags, last_movement_at from stock_balance where plant_id = ? order by location, item").param(plantId).query().listOfRows();
  }

  public record CountRequest(@NotNull UUID plantId, @NotBlank String location, @NotBlank String item, @NotNull @PositiveOrZero BigDecimal physicalMt, @NotNull BigDecimal ratePerQuintal) {}

  @PostMapping("/counts") @PreAuthorize("@perm.can('INVENTORY','CREATE')") @Transactional
  public StockVariance count(@Valid @RequestBody CountRequest r, Authentication who) {
    Map<String, Object> m = jdbc.sql("""
        select coalesce(sum(qty_mt) filter (where movement = 'OPENING'),0) opening,
               coalesce(sum(qty_mt) filter (where movement in ('RECEIPT','TRANSFER_IN')),0) receipts,
               coalesce(-sum(qty_mt) filter (where movement in ('ISSUE','TRANSFER_OUT')),0) issues,
               coalesce(-sum(qty_mt) filter (where movement = 'CONSUMPTION'),0) consumption,
               coalesce(sum(qty_mt) filter (where movement = 'OUTPUT'),0) output,
               coalesce(-sum(qty_mt) filter (where movement = 'DISPATCH'),0) dispatch,
               coalesce(sum(qty_mt) filter (where movement = 'ADJUSTMENT'),0) adjustments
        from stock_ledger where plant_id = ? and location = ? and item = ?""").params(r.plantId(), r.location(), r.item()).query().singleRow();
    StockMovements sm = new StockMovements(d(m, "opening"), d(m, "receipts"), d(m, "issues"), d(m, "consumption"), d(m, "output"), d(m, "dispatch"), d(m, "adjustments"));
    StockVariance v = new StockReconciliation(APPROVAL_THRESHOLD_PCT).reconcile(sm, r.physicalMt(), r.ratePerQuintal());
    audit.record(who.getName(), "stock.count", r.location() + " · " + r.item(), v.bookMt().toPlainString(), r.physicalMt().toPlainString(), null);
    return v;
  }

  private static BigDecimal d(Map<String, Object> m, String k) { return (BigDecimal) m.get(k); }
}
