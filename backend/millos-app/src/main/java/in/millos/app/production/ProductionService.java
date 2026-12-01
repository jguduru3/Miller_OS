package in.millos.app.production;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.audit.AuditService;
import in.millos.domain.production.LotKind;
import in.millos.domain.production.LotStatus;
import in.millos.domain.production.Operator;
import in.millos.domain.production.OutputItems;
import in.millos.domain.production.ProductionLot;
import in.millos.domain.production.ProductionRuleViolation;
import in.millos.domain.trace.LotGenealogy;
import in.millos.domain.yield.Fraction;
import in.millos.domain.yield.MassBalance;
import in.millos.domain.yield.MassBalanceResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production lots. Each method is one transaction: lock the lot, apply the tested domain rule, then write the journal
 * (lot_movement), the stock ledger and the audit entry together. The database re-checks the critical rules itself:
 * outputs never exceed input, closed lots are frozen, stock never goes negative.
 */
@Service
public class ProductionService {
  static final BigDecimal DEFAULT_TOLERANCE_PCT = new BigDecimal("1.0");
  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final ObjectMapper json;

  public ProductionService(JdbcClient jdbc, AuditService audit, ObjectMapper json) { this.jdbc = jdbc; this.audit = audit; this.json = json; }

  public record OpenLotRequest(UUID plantId, String kind, String variety, BigDecimal plannedMt, String machine) {}
  public record IssueRequest(String location, String item, BigDecimal kg, UUID sourceLotId) {}
  /** item: optionally a catalogue grade (for example RICE-1121-DUBAR) instead of the fraction's standard item. */
  public record OutputRequest(String fraction, BigDecimal kg, String location, String item) {
    public OutputRequest(String fraction, BigDecimal kg, String location) { this(fraction, kg, location, null); }
  }
  public record ReverseRequest(Long movementId, String reason) {}
  public record ReasonRequest(String reason) {}
  public record LotView(UUID id, String lotNo, String kind, String status, Boolean custody, BigDecimal inputKg, Map<String, BigDecimal> outputsKg,
                        long version, MassBalanceResult balance) {}

  record Stored(UUID id, UUID plantId, String variety, ProductionLot lot) {}

  @Transactional
  public LotView open(OpenLotRequest r, Authentication who) {
    Operator op = operator(who);
    LotKind kind = kind(r.kind());
    String plantCode = jdbc.sql("select code from plant where id = ?").param(r.plantId()).query(String.class).optional()
        .orElseThrow(() -> new IllegalArgumentException("Unknown plant " + r.plantId()));
    // Serialise numbering per plant and step; numbers are never reused.
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('lot_no:' || ?::text || ':' || ?, 0))").params(r.plantId(), kind.name()).query().singleRow();
    String prefix = kind.prefix() + "-" + plantCode + "-";
    int next = jdbc.sql("select coalesce(max(substring(lot_no from '([0-9]+)$')::int), 0) + 1 from production_lot where plant_id = ? and lot_no like ?")
        .params(r.plantId(), prefix + "%").query(Integer.class).single();
    String lotNo = prefix + String.format("%04d", next);
    ProductionLot lot = ProductionLot.open(lotNo, kind, op);
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into production_lot(id, tenant_id, plant_id, lot_no, kind, machine, variety, planned_mt, status, opened_by)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, 'OPEN', ?)""")
        .params(id, r.plantId(), lotNo, kind.name(), r.machine(), r.variety(), r.plannedMt(), op.name()).update();
    audit.record(op.name(), "production.lot.open", lotNo, null, kind.name() + (r.variety() == null ? "" : " " + r.variety()), null);
    return new LotView(id, lotNo, kind.name(), LotStatus.OPEN.name(), null, BigDecimal.ZERO, Map.of(), 0, null);
  }

  /** Issues material from a stock location into the lot; the stock ledger refuses to go negative. */
  @Transactional
  public LotView issue(UUID id, IssueRequest r, Authentication who) {
    Stored s = lock(id); Operator op = operator(who);
    if (r.location() == null || r.location().isBlank() || r.item() == null || r.item().isBlank())
      throw new ProductionRuleViolation("Choose the location and item to issue from");
    boolean custody = OutputItems.isCustodyItem(r.item());
    s.lot().issueInput(r.kg(), custody, op);
    stock(s, r.location(), r.item(), "CONSUMPTION", r.kg().negate(), "Issue to " + s.lot().lotNo());
    String sourceLotNo = null;
    if (r.sourceLotId() != null) {
      sourceLotNo = jdbc.sql("select lot_no from production_lot where id = ?").param(r.sourceLotId()).query(String.class).optional()
          .orElseThrow(() -> new IllegalArgumentException("Unknown source lot " + r.sourceLotId()));
      LotGenealogy g = genealogy();
      try { g.link(sourceLotNo, s.lot().lotNo()); } catch (IllegalArgumentException e) { throw new ProductionRuleViolation(e.getMessage()); }
      jdbc.sql("""
          insert into lot_link(tenant_id, parent_ref, child_ref, qty_mt) values (current_tenant(), ?, ?, ?)
          on conflict (tenant_id, parent_ref, child_ref) do update set qty_mt = coalesce(lot_link.qty_mt, 0) + excluded.qty_mt""")
          .params(sourceLotNo, s.lot().lotNo(), mt(r.kg())).update();
    }
    jdbc.sql("""
        insert into lot_movement(tenant_id, lot_id, kind, kg, location, item, source_lot_id, actor)
        values (current_tenant(), ?, 'INPUT', ?, ?, ?, ?, ?)""")
        .params(id, r.kg(), r.location(), r.item(), r.sourceLotId(), op.name()).update();
    save(s, null);
    audit.record(op.name(), "production.lot.input", s.lot().lotNo(), null, r.kg().toPlainString() + " kg " + r.item() + " from " + r.location()
        + (sourceLotNo == null ? "" : " (lot " + sourceLotNo + ")"), null);
    return view(id, s.lot(), tolerance());
  }

  /** Records a produced fraction and posts it to stock as the matching item (custody output stays custody). */
  @Transactional
  public LotView output(UUID id, OutputRequest r, Authentication who) {
    Stored s = lock(id); Operator op = operator(who);
    Fraction f = fraction(r.fraction());
    s.lot().recordOutput(f, r.kg(), op);
    var item = OutputItems.itemFor(f, s.variety(), Boolean.TRUE.equals(s.lot().custody()));
    if (r.item() != null && !r.item().isBlank()) {
      String code = r.item().trim().toUpperCase();
      if (Boolean.TRUE.equals(s.lot().custody())) throw new ProductionRuleViolation("A custody lot's output stays custody rice; it does not take a grade");
      String kind = jdbc.sql("select kind from item_master where tenant_id = current_tenant() and code = ? and active").param(code).query(String.class).optional()
          .orElseThrow(() -> new ProductionRuleViolation(code + " is not in the item catalogue; add it under Items and grades"));
      if (!OutputItems.fits(f, kind)) throw new ProductionRuleViolation(code + " is a " + kind.toLowerCase() + " item and cannot record " + f.name().toLowerCase().replace('_', ' '));
      item = java.util.Optional.of(code);
    }
    if (item.isPresent()) {
      if (r.location() == null || r.location().isBlank()) throw new ProductionRuleViolation("Choose where the " + f + " was stored");
      stock(s, r.location(), item.get(), "OUTPUT", r.kg(), "Output of " + s.lot().lotNo());
    }
    jdbc.sql("""
        insert into lot_movement(tenant_id, lot_id, kind, fraction, kg, location, item, actor)
        values (current_tenant(), ?, 'OUTPUT', ?, ?, ?, ?, ?)""")
        .params(id, f.name(), r.kg(), item.isPresent() ? r.location() : null, item.orElse(null), op.name()).update();
    save(s, null);
    audit.record(op.name(), "production.lot.output", s.lot().lotNo(), null, f + " " + r.kg().toPlainString() + " kg", null);
    return view(id, s.lot(), tolerance());
  }

  /** Undoes one journal entry in full (approver + reason) and puts stock back where it came from. */
  @Transactional
  public LotView reverse(UUID id, ReverseRequest r, Authentication who) {
    Stored s = lock(id); Operator op = operator(who);
    if (r.movementId() == null) throw new ProductionRuleViolation("Choose the entry to reverse");
    Map<String, Object> m = jdbc.sql("select kind, fraction, kg, location, item from lot_movement where id = ? and lot_id = ?")
        .params(r.movementId(), id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new ProductionRuleViolation("Entry " + r.movementId() + " does not belong to lot " + s.lot().lotNo()));
    String kind = (String) m.get("kind");
    if ("REVERSAL".equals(kind)) throw new ProductionRuleViolation("A reversal cannot itself be reversed; record the correct entry instead");
    BigDecimal kg = (BigDecimal) m.get("kg");
    Fraction f = "INPUT".equals(kind) ? null : Fraction.valueOf((String) m.get("fraction"));
    s.lot().reverse(f, kg, op, r.reason());
    String location = (String) m.get("location"), item = (String) m.get("item");
    if (item != null) stock(s, location, item, "ADJUSTMENT", "INPUT".equals(kind) ? kg : kg.negate(), "Reversal in " + s.lot().lotNo() + ": " + r.reason());
    jdbc.sql("""
        insert into lot_movement(tenant_id, lot_id, kind, fraction, kg, location, item, actor, reason, reverses_id)
        values (current_tenant(), ?, 'REVERSAL', ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, f == null ? "INPUT" : f.name(), kg, location, item, op.name(), r.reason(), r.movementId()).update();
    save(s, null);
    audit.record(op.name(), "production.lot.reverse", s.lot().lotNo(), kind + " " + kg.toPlainString() + " kg", "reversed", r.reason());
    return view(id, s.lot(), tolerance());
  }

  @Transactional
  public LotView close(UUID id, ReasonRequest r, Authentication who) {
    Stored s = lock(id); Operator op = operator(who);
    BigDecimal tol = tolerance();
    String reason = r == null ? null : r.reason();
    MassBalanceResult res = s.lot().close(new MassBalance(tol), op, reason);
    String result;
    try { result = json.writeValueAsString(Map.of("headRiceYieldPct", res.headRiceYieldPct(), "totalRiceOutturnPct", res.totalRiceOutturnPct(),
        "unaccountedKg", res.unaccountedKg(), "unaccountedPct", res.unaccountedPct(), "exception", res.exception(), "tolerancePct", tol)); }
    catch (Exception e) { throw new IllegalStateException(e); }
    save(s, result, op.name(), res.exception() ? reason : null);
    audit.record(op.name(), res.exception() ? "production.lot.close.exception" : "production.lot.close", s.lot().lotNo(), null,
        "HRY " + res.headRiceYieldPct() + "% · unaccounted " + res.unaccountedPct() + "%", res.exception() ? reason : null);
    return view(id, s.lot(), tol);
  }

  @Transactional
  public LotView reopen(UUID id, ReasonRequest r, Authentication who) {
    Stored s = lock(id); Operator op = operator(who);
    String reason = r == null ? null : r.reason();
    s.lot().reopen(op, reason);
    save(s, null);
    audit.record(op.name(), "production.lot.reopen", s.lot().lotNo(), "CLOSED", "OPEN", reason);
    return view(id, s.lot(), tolerance());
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> list(UUID plantId, String status) {
    return jdbc.sql("""
        select l.id, l.lot_no as "lotNo", l.kind, l.variety, l.machine, l.status, l.custody, l.planned_mt as "plannedMt",
               coalesce((select kg from lot_output o where o.lot_id = l.id and o.fraction = 'INPUT'), 0) as "inputKg",
               coalesce((select kg from lot_output o where o.lot_id = l.id and o.fraction = 'HEAD_RICE'), 0) as "headRiceKg",
               l.opened_at as "openedAt", l.closed_at as "closedAt", (l.close_result ->> 'exception')::boolean as "massBalanceException"
        from production_lot l where l.plant_id = ? and (?::text is null or l.status = ?::text) order by l.opened_at desc limit 500""")
        .params(plantId, status, status).query().listOfRows();
  }

  /** Lot with its journal, totals, live mass balance, QC results and genealogy both ways. */
  @Transactional(readOnly = true)
  public Map<String, Object> detail(UUID id) {
    Map<String, Object> l = jdbc.sql("""
        select l.id, l.lot_no as "lotNo", l.kind, l.variety, l.machine, l.status, l.custody, l.planned_mt as "plannedMt", l.version,
               l.opened_at as "openedAt", l.opened_by as "openedBy", l.closed_at as "closedAt", l.closed_by as "closedBy",
               l.close_reason as "closeReason", l.close_result::text as "closeResult", p.code as "plant"
        from production_lot l join plant p on p.id = l.plant_id where l.id = ?""").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new LotNotFound(id));
    Map<String, Object> out = new LinkedHashMap<>(l);
    try { out.put("closeResult", l.get("closeResult") == null ? null : json.readValue((String) l.get("closeResult"), JsonNode.class)); }
    catch (Exception e) { throw new IllegalStateException(e); }
    Stored s = read(id, false);
    out.put("inputKg", s.lot().inputKg());
    out.put("outputsKg", names(s.lot().outputsKg()));
    out.put("balance", s.lot().inputKg().signum() > 0 ? s.lot().balance(new MassBalance(tolerance())) : null);
    out.put("movements", jdbc.sql("""
        select id, kind, fraction, kg, location, item, actor, reason, reverses_id as "reverses", occurred_at as "at"
        from lot_movement where lot_id = ? order by id""").param(id).query().listOfRows());
    out.put("qc", jdbc.sql("select report_no as \"reportNo\", shift, results::text as results, verdict, tested_at as \"at\" from qc_test where lot_id = ? order by tested_at desc limit 50")
        .param(id).query().listOfRows());
    LotGenealogy g = genealogy();
    String lotNo = (String) l.get("lotNo");
    out.put("upstream", g.upstream(lotNo));
    out.put("downstream", g.downstream(lotNo));
    return out;
  }

  // ---------------------------------------------------------------------------------------------------------------

  private Stored lock(UUID id) { return read(id, true); }

  private Stored read(UUID id, boolean forUpdate) {
    Map<String, Object> row = jdbc.sql("select id, plant_id, lot_no, kind, status, custody, variety, version from production_lot where id = ?" + (forUpdate ? " for update" : ""))
        .param(id).query().listOfRows().stream().findFirst().orElseThrow(() -> new LotNotFound(id));
    Map<Fraction, BigDecimal> outputs = new EnumMap<>(Fraction.class);
    BigDecimal input = BigDecimal.ZERO;
    for (Map<String, Object> o : jdbc.sql("select fraction, kg from lot_output where lot_id = ?").param(id).query().listOfRows()) {
      String f = (String) o.get("fraction");
      BigDecimal kg = (BigDecimal) o.get("kg");
      if ("INPUT".equals(f)) input = kg; else outputs.put(Fraction.valueOf(f), kg);
    }
    ProductionLot lot = ProductionLot.restore((String) row.get("lot_no"), LotKind.valueOf((String) row.get("kind")), LotStatus.valueOf((String) row.get("status")),
        (Boolean) row.get("custody"), input, outputs, ((Number) row.get("version")).longValue());
    return new Stored(id, (UUID) row.get("plant_id"), (String) row.get("variety"), lot);
  }

  private void save(Stored s, String closeResult) { save(s, closeResult, null, null); }

  private void save(Stored s, String closeResult, String closedBy, String closeReason) {
    ProductionLot l = s.lot();
    boolean closed = l.status() == LotStatus.CLOSED;
    int n = jdbc.sql("""
        update production_lot set status = ?, custody = ?, version = version + 1,
          closed_at = case when ? then coalesce(closed_at, now()) else null end,
          closed_by = case when ? then coalesce(?, closed_by) else null end,
          close_reason = case when ? then coalesce(?, close_reason) else null end,
          close_result = case when ? then coalesce(?::jsonb, close_result) else null end
        where id = ? and version = ?""")
        .params(l.status().name(), l.custody(), closed, closed, closedBy, closed, closeReason, closed, closeResult, s.id(), l.version()).update();
    if (n != 1) throw new OptimisticLockingFailureException("Lot " + l.lotNo() + " was changed by someone else; reload and retry");
  }

  private void stock(Stored s, String location, String item, String movement, BigDecimal signedKg, String reference) {
    jdbc.sql("""
        insert into stock_ledger(tenant_id, plant_id, location, item, lot_ref, movement, qty_mt, reference)
        values (current_tenant(), ?, ?, ?, ?, ?, ?, ?)""")
        .params(s.plantId(), location, item, s.lot().lotNo(), movement, mt(signedKg), reference).update();
  }

  private LotGenealogy genealogy() {
    LotGenealogy g = new LotGenealogy();
    for (Map<String, Object> e : jdbc.sql("select parent_ref, child_ref from lot_link order by linked_at").query().listOfRows())
      g.link((String) e.get("parent_ref"), (String) e.get("child_ref"));
    return g;
  }

  /** Mill setting 'production': {"massBalanceTolerancePct": 1.0}. */
  private BigDecimal tolerance() {
    return jdbc.sql("select value ->> 'massBalanceTolerancePct' from tenant_setting where key = 'production'").query(String.class).optional()
        .filter(v -> v != null && !v.isBlank()).map(BigDecimal::new).orElse(DEFAULT_TOLERANCE_PCT);
  }

  private LotView view(UUID id, ProductionLot l, BigDecimal tol) {
    MassBalanceResult b = tol != null && l.inputKg().signum() > 0 ? l.balance(new MassBalance(tol)) : null;
    return new LotView(id, l.lotNo(), l.kind().name(), l.status().name(), l.custody(), l.inputKg(), names(l.outputsKg()), l.version() + 1, b);
  }

  private static Map<String, BigDecimal> names(Map<Fraction, BigDecimal> m) {
    Map<String, BigDecimal> out = new LinkedHashMap<>();
    m.forEach((f, kg) -> out.put(f.name(), kg));
    return out;
  }

  private static BigDecimal mt(BigDecimal kg) { return kg.divide(THOUSAND, 3, RoundingMode.HALF_UP); }

  private static LotKind kind(String k) {
    try { return LotKind.valueOf(k == null ? "" : k.trim().toUpperCase()); }
    catch (IllegalArgumentException e) { throw new ProductionRuleViolation("Production step must be one of PARBOIL, MILLING, SORTEX, PACKING"); }
  }

  private static Fraction fraction(String f) {
    try { return Fraction.valueOf(f == null ? "" : f.trim().toUpperCase()); }
    catch (IllegalArgumentException e) { throw new ProductionRuleViolation("Fraction must be one of HEAD_RICE, BROKEN, REJECTION, BRAN, HUSK, MOISTURE_LOSS, OTHER"); }
  }

  static final Set<String> APPROVER_ROLES = Set.of("OWNER", "MILL_MANAGER", "PRODUCTION_MANAGER");

  static Operator operator(Authentication who) {
    boolean approver = who.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).anyMatch(APPROVER_ROLES::contains);
    return new Operator(who.getName(), approver);
  }

  public static class LotNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public LotNotFound(UUID id) { super("Production lot " + id + " not found"); }
  }
}
