package in.millos.app.stock;

import in.millos.app.audit.AuditService;
import in.millos.domain.stock.CountDecision;
import in.millos.domain.stock.FifoAgeing;
import in.millos.domain.stock.StockMovements;
import in.millos.domain.stock.StockReconciliation;
import in.millos.domain.stock.StockRuleViolation;
import in.millos.domain.stock.StockVariance;
import in.millos.domain.stock.Transfer;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Godowns and stock: location master with capacity, transfers, physical counts that correct the book (small variances
 * at once, larger ones after the owner or mill manager decides), FIFO ageing and minimum levels. The ledger stays
 * append-only; the database refuses negative stock, overfilled locations and unbalanced transfers.
 */
@Service
public class InventoryService {
  static final BigDecimal DEFAULT_COUNT_APPROVAL_PCT = new BigDecimal("0.5");
  static final Set<String> APPROVER_ROLES = Set.of("OWNER", "MILL_MANAGER");
  static final Set<String> KINDS = Set.of("SILO", "GODOWN", "YARD", "BIN", "OTHER");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public InventoryService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record LocationRequest(UUID plantId, String code, String kind, BigDecimal capacityMt, Boolean active) {}
  public record TransferRequest(UUID plantId, String from, String to, String item, BigDecimal qtyMt, Integer bags) {}
  public record CountRequest(UUID plantId, String location, String item, BigDecimal physicalMt, BigDecimal ratePerQuintal) {}
  public record CountResult(UUID id, String status, BigDecimal bookMt, BigDecimal physicalMt, BigDecimal varianceMt, BigDecimal variancePct,
                            BigDecimal varianceValue, boolean needsOwnerApproval) {}
  public record DecisionRequest(boolean approve, String reason) {}
  public record ReorderRequest(UUID plantId, String item, BigDecimal minMt) {}

  // ---------------------------------------------------------------- locations

  /** Locations with what they hold now and how full they are. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> locations(UUID plantId) {
    return jdbc.sql("""
        select l.id, l.code, l.kind, l.capacity_mt as "capacityMt", l.active,
               coalesce((select sum(s.qty_mt) from stock_ledger s where s.plant_id = l.plant_id and s.location = l.code), 0) as "qtyMt"
        from stock_location l where l.plant_id = ? order by l.active desc, l.kind, l.code""").param(plantId).query().listOfRows();
  }

  @Transactional
  public Map<String, Object> saveLocation(LocationRequest r, Authentication who) {
    String code = r.code() == null ? "" : r.code().trim();
    if (code.isEmpty() || code.length() > 40) throw new StockRuleViolation("Location name is required (up to 40 characters)");
    String kind = r.kind() == null ? "GODOWN" : r.kind().trim().toUpperCase();
    if (!KINDS.contains(kind)) throw new StockRuleViolation("Location type must be one of SILO, GODOWN, YARD, BIN, OTHER");
    if (r.capacityMt() != null && r.capacityMt().signum() <= 0) throw new StockRuleViolation("Capacity must be positive, or left empty");
    if (r.capacityMt() != null) {
      BigDecimal held = jdbc.sql("select coalesce(sum(qty_mt), 0) from stock_ledger where plant_id = ? and location = ?").params(r.plantId(), code).query(BigDecimal.class).single();
      if (held.compareTo(r.capacityMt()) > 0) throw new StockRuleViolation(code + " already holds " + held.toPlainString() + " MT, more than the capacity entered");
    }
    jdbc.sql("""
        insert into stock_location(tenant_id, plant_id, code, kind, capacity_mt, active) values (current_tenant(), ?, ?, ?, ?, coalesce(?, true))
        on conflict (tenant_id, plant_id, code) do update set kind = excluded.kind, capacity_mt = excluded.capacity_mt, active = excluded.active""")
        .params(r.plantId(), code, kind, r.capacityMt(), r.active()).update();
    audit.record(who.getName(), "stock.location.save", code, null, kind + (r.capacityMt() == null ? "" : " cap " + r.capacityMt().toPlainString()), null);
    return Map.of("code", code, "kind", kind);
  }

  // ---------------------------------------------------------------- transfers

  /** Out of one place, into another, as one transfer; the database refuses negative stock, overfilling and imbalance. */
  @Transactional
  public Map<String, Object> transfer(TransferRequest r, Authentication who) {
    Transfer t = new Transfer(r.from(), r.to(), r.item(), r.qtyMt());
    String plantCode = jdbc.sql("select code from plant where id = ?").param(r.plantId()).query(String.class).optional()
        .orElseThrow(() -> new StockRuleViolation("Unknown plant " + r.plantId()));
    if (jdbc.sql("select count(*) from stock_location where plant_id = ? and code = ? and not active").params(r.plantId(), t.toLocation().trim()).query(Long.class).single() > 0)
      throw new StockRuleViolation(t.toLocation().trim() + " is closed for use");
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('transfer_no:' || current_tenant()::text, 0))").query().singleRow();
    String prefix = "TR-" + plantCode + "-";
    int next = jdbc.sql("select coalesce(max(substring(transfer_ref from '([0-9]+)$')::int), 0) + 1 from stock_ledger where transfer_ref like ?")
        .param(prefix + "%").query(Integer.class).single();
    String ref = prefix + String.format("%05d", next);
    String from = t.fromLocation().trim(), to = t.toLocation().trim(), item = t.item().trim();
    jdbc.sql("""
        insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, reference, transfer_ref) values
          (current_tenant(), ?, ?, ?, 'TRANSFER_OUT', ?, ?, ?, ?),
          (current_tenant(), ?, ?, ?, 'TRANSFER_IN', ?, ?, ?, ?)""")
        .params(r.plantId(), from, item, t.qtyMt().negate(), r.bags() == null ? null : -r.bags(), ref + " to " + to, ref,
            r.plantId(), to, item, t.qtyMt(), r.bags(), ref + " from " + from, ref).update();
    audit.record(who.getName(), "stock.transfer", ref, from, to + " · " + item + " · " + t.qtyMt().toPlainString() + " MT", null);
    return Map.of("transferRef", ref, "from", from, "to", to, "item", item, "qtyMt", t.qtyMt());
  }

  // ---------------------------------------------------------------- physical counts

  /**
   * Physical count against book. Within the mill's tolerance the correction posts at once; beyond it the count waits for
   * the owner or mill manager (who did not count). Mill setting 'inventory': {"countApprovalPct": 0.5}.
   */
  @Transactional
  public CountResult count(CountRequest r, Authentication who) {
    if (r.physicalMt() == null || r.physicalMt().signum() < 0) throw new StockRuleViolation("Physical quantity cannot be negative");
    if (r.ratePerQuintal() == null || r.ratePerQuintal().signum() < 0) throw new StockRuleViolation("Enter the value rate per quintal");
    lockStock(r.plantId(), r.location(), r.item());
    StockVariance v = new StockReconciliation(countApprovalPct()).reconcile(bookMovements(r.plantId(), r.location(), r.item()), r.physicalMt(), r.ratePerQuintal());
    String status = v.needsOwnerApproval() ? "PENDING" : "POSTED";
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into stock_count(id, tenant_id, plant_id, location, item, book_mt, physical_mt, variance_mt, variance_pct, rate_per_qtl, variance_value, status, counted_by, posted_mt)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, r.plantId(), r.location(), r.item(), v.bookMt(), v.physicalMt(), v.varianceMt(), v.variancePct(), r.ratePerQuintal(), v.varianceValue(), status, who.getName(),
            "POSTED".equals(status) ? v.varianceMt() : null).update();
    if ("POSTED".equals(status) && v.varianceMt().signum() != 0) adjust(r.plantId(), r.location(), r.item(), v.varianceMt(), "Count " + id.toString().substring(0, 8) + " within tolerance");
    audit.record(who.getName(), "stock.count", r.location() + " · " + r.item(), v.bookMt().toPlainString(), r.physicalMt().toPlainString() + " (" + status + ")", null);
    return new CountResult(id, status, v.bookMt(), v.physicalMt(), v.varianceMt(), v.variancePct(), v.varianceValue(), v.needsOwnerApproval());
  }

  /** Approve (post the correction to today's book) or reject (recount). Approver, not the counter; rejecting needs a reason. */
  @Transactional
  public Map<String, Object> decide(UUID countId, DecisionRequest r, Authentication who) {
    Map<String, Object> c = jdbc.sql("select plant_id, location, item, physical_mt, status, counted_by from stock_count where id = ? for update")
        .param(countId).query().listOfRows().stream().findFirst().orElseThrow(() -> new StockNotFound("Count " + countId + " not found"));
    boolean approver = who.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).anyMatch(APPROVER_ROLES::contains);
    CountDecision.require((String) c.get("status"), approver, (String) c.get("counted_by"), who.getName(), r.approve(), r.reason());
    UUID plant = (UUID) c.get("plant_id");
    String location = (String) c.get("location"), item = (String) c.get("item");
    if (!r.approve()) {
      jdbc.sql("update stock_count set status = 'REJECTED', decided_by = ?, decided_at = now(), decision_reason = ? where id = ?").params(who.getName(), r.reason().trim(), countId).update();
      audit.record(who.getName(), "stock.count.reject", location + " · " + item, null, null, r.reason().trim());
      return Map.of("id", countId, "status", "REJECTED");
    }
    lockStock(plant, location, item);
    // Stock may have moved since the count: post what makes today's book equal the counted quantity.
    BigDecimal book = jdbc.sql("select coalesce(sum(qty_mt), 0) from stock_ledger where plant_id = ? and location = ? and item = ?").params(plant, location, item).query(BigDecimal.class).single();
    BigDecimal post = ((BigDecimal) c.get("physical_mt")).subtract(book);
    if (post.signum() != 0) adjust(plant, location, item, post, "Count " + countId.toString().substring(0, 8) + " approved by " + who.getName());
    jdbc.sql("update stock_count set status = 'POSTED', decided_by = ?, decided_at = now(), decision_reason = ?, posted_mt = ? where id = ?")
        .params(who.getName(), r.reason() == null || r.reason().isBlank() ? null : r.reason().trim(), post, countId).update();
    audit.record(who.getName(), "stock.count.adjust.approve", location + " · " + item, book.toPlainString(), c.get("physical_mt").toString(), r.reason() == null || r.reason().isBlank() ? "approved" : r.reason().trim());
    return Map.of("id", countId, "status", "POSTED", "postedMt", post);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> counts(UUID plantId, String status) {
    return jdbc.sql("""
        select id, location, item, book_mt as "bookMt", physical_mt as "physicalMt", variance_mt as "varianceMt", variance_pct as "variancePct",
               variance_value as "varianceValue", status, counted_by as "countedBy", counted_at as "countedAt", decided_by as "decidedBy",
               decided_at as "decidedAt", decision_reason as "decisionReason", posted_mt as "postedMt"
        from stock_count where plant_id = ? and (?::text is null or status = ?::text) order by counted_at desc limit 200""")
        .params(plantId, status, status).query().listOfRows();
  }

  // ---------------------------------------------------------------- ageing, minimum levels, movements

  /** FIFO age of what each location holds, per item. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> ageing(UUID plantId) {
    Map<String, List<FifoAgeing.Movement>> byKey = new LinkedHashMap<>();
    for (Map<String, Object> m : jdbc.sql("select location, item, qty_mt, occurred_at from stock_ledger where plant_id = ? order by location, item, occurred_at, id")
        .param(plantId).query().listOfRows())
      byKey.computeIfAbsent(m.get("location") + "\u0000" + m.get("item"), k -> new ArrayList<>())
          .add(new FifoAgeing.Movement(instant(m.get("occurred_at")), (BigDecimal) m.get("qty_mt")));
    Instant now = Instant.now(clock);
    List<Map<String, Object>> out = new ArrayList<>();
    byKey.forEach((k, list) -> {
      FifoAgeing.Ageing a = FifoAgeing.of(list, now);
      if (a.total().signum() <= 0) return;
      String[] parts = k.split("\u0000", 2);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("location", parts[0]); row.put("item", parts[1]); row.put("qtyMt", a.total());
      row.put("upTo30", a.upTo30()); row.put("d31to90", a.d31to90()); row.put("d91to180", a.d91to180()); row.put("over180", a.over180()); row.put("oldestDays", a.oldestDays());
      out.add(row);
    });
    return out;
  }

  @Transactional
  public Map<String, Object> setMinimum(ReorderRequest r, Authentication who) {
    if (r.item() == null || r.item().isBlank()) throw new StockRuleViolation("Choose the item");
    if (r.minMt() == null || r.minMt().signum() < 0) throw new StockRuleViolation("Minimum stock cannot be negative");
    jdbc.sql("""
        insert into stock_reorder(tenant_id, plant_id, item, min_mt, updated_by) values (current_tenant(), ?, ?, ?, ?)
        on conflict (tenant_id, plant_id, item) do update set min_mt = excluded.min_mt, updated_by = excluded.updated_by, updated_at = now()""")
        .params(r.plantId(), r.item().trim(), r.minMt(), who.getName()).update();
    audit.record(who.getName(), "stock.minimum.set", r.item().trim(), null, r.minMt().toPlainString(), null);
    return Map.of("item", r.item().trim(), "minMt", r.minMt());
  }

  /** Minimum levels with current stock; "below" marks items to replenish. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> minimums(UUID plantId) {
    return jdbc.sql("""
        select r.item, r.min_mt as "minMt", coalesce((select sum(s.qty_mt) from stock_ledger s where s.plant_id = r.plant_id and s.item = r.item), 0) as "qtyMt",
               coalesce((select sum(s.qty_mt) from stock_ledger s where s.plant_id = r.plant_id and s.item = r.item), 0) < r.min_mt as below
        from stock_reorder r where r.plant_id = ? order by below desc, r.item""").param(plantId).query().listOfRows();
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> movements(UUID plantId, String location, String item) {
    return jdbc.sql("""
        select id, location, item, movement, qty_mt as "qtyMt", bags, reference, lot_ref as "lotRef", transfer_ref as "transferRef", occurred_at as "at"
        from stock_ledger where plant_id = ? and (?::text is null or location = ?::text) and (?::text is null or item = ?::text)
        order by occurred_at desc, id desc limit 300""").params(plantId, location, location, item, item).query().listOfRows();
  }

  // ---------------------------------------------------------------- helpers

  private void adjust(UUID plant, String location, String item, BigDecimal qtyMt, String reference) {
    jdbc.sql("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values (current_tenant(), ?, ?, ?, 'ADJUSTMENT', ?, ?)")
        .params(plant, location, item, qtyMt, reference).update();
  }

  /** Same key as the database's negative-stock lock, so a count and an issue at the same place cannot interleave. */
  private void lockStock(UUID plant, String location, String item) {
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('stock:' || current_tenant()::text || ':' || ?::text || ':' || ? || ':' || ?, 0))")
        .params(plant, location, item).query().singleRow();
  }

  private StockMovements bookMovements(UUID plant, String location, String item) {
    Map<String, Object> m = jdbc.sql("""
        select coalesce(sum(qty_mt) filter (where movement = 'OPENING'),0) opening,
               coalesce(sum(qty_mt) filter (where movement in ('RECEIPT','TRANSFER_IN')),0) receipts,
               coalesce(-sum(qty_mt) filter (where movement in ('ISSUE','TRANSFER_OUT')),0) issues,
               coalesce(-sum(qty_mt) filter (where movement = 'CONSUMPTION'),0) consumption,
               coalesce(sum(qty_mt) filter (where movement = 'OUTPUT'),0) output,
               coalesce(-sum(qty_mt) filter (where movement = 'DISPATCH'),0) dispatch,
               coalesce(sum(qty_mt) filter (where movement = 'ADJUSTMENT'),0) adjustments
        from stock_ledger where plant_id = ? and location = ? and item = ?""").params(plant, location, item).query().singleRow();
    return new StockMovements(d(m, "opening"), d(m, "receipts"), d(m, "issues"), d(m, "consumption"), d(m, "output"), d(m, "dispatch"), d(m, "adjustments"));
  }

  private BigDecimal countApprovalPct() {
    return jdbc.sql("select value ->> 'countApprovalPct' from tenant_setting where key = 'inventory'").query(String.class).optional()
        .filter(v -> v != null && !v.isBlank()).map(BigDecimal::new).orElse(DEFAULT_COUNT_APPROVAL_PCT);
  }

  private static BigDecimal d(Map<String, Object> m, String k) { return (BigDecimal) m.get(k); }

  private static Instant instant(Object o) {
    if (o instanceof Timestamp ts) return ts.toInstant();
    if (o instanceof OffsetDateTime odt) return odt.toInstant();
    if (o instanceof Instant i) return i;
    throw new IllegalStateException("Unexpected time type " + (o == null ? "null" : o.getClass()));
  }

  public static class StockNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public StockNotFound(String message) { super(message); }
  }
}
