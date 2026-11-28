package in.millos.app.gate;

import in.millos.app.audit.AuditService;
import in.millos.domain.gate.Actor;
import in.millos.domain.gate.Desk;
import in.millos.domain.gate.GateToken;
import in.millos.domain.gate.Weighment;
import in.millos.domain.purchase.PurchaseBill;
import in.millos.domain.purchase.PurchaseBillCalculator;
import in.millos.domain.purchase.PurchaseType;
import in.millos.domain.purchase.WeighedReceipt;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for the paddy intake flow. Each method is one transaction:
 * lock token, apply the domain rule, persist new state + events + weighment/stock/bill, write the audit entry.
 */
@Service
public class GateService {
  private final GateRepository repo;
  private final AuditService audit;
  private final PurchaseSettingsProvider settings;
  private final JdbcClient jdbc;
  private final Clock clock;

  public GateService(GateRepository repo, AuditService audit, PurchaseSettingsProvider settings, JdbcClient jdbc, Clock clock) {
    this.repo = repo; this.audit = audit; this.settings = settings; this.jdbc = jdbc; this.clock = clock;
  }

  @Transactional
  public TokenView open(OpenTokenRequest r, Authentication who) {
    Actor a = actor(who);
    // plant is under row-level security: another mill's plant (or a made-up id) is simply not visible here.
    if (jdbc.sql("select count(*) from plant where id = ?").param(r.plantId()).query(Long.class).single() == 0)
      throw new IllegalArgumentException("Unknown plant " + r.plantId());
    int number = repo.nextTokenNumber(r.plantId()); // also takes the plant's token lock, so the check below cannot race
    String vehicle = r.vehicleNo().trim().replaceAll("\\s+", " ").toUpperCase();
    jdbc.sql("""
        select token_no from gate_token where plant_id = ? and stage not in ('EXITED','REJECTED')
          and regexp_replace(upper(vehicle_no), '\\s', '', 'g') = ? limit 1""")
        .params(r.plantId(), vehicle.replace(" ", "")).query(Integer.class).optional()
        .ifPresent(open -> { throw new in.millos.domain.gate.GateRuleViolation("Vehicle " + vehicle + " already has an open token #" + open); });
    GateToken t = GateToken.open(number, vehicle, r.partyName(), a, now());
    UUID id = repo.insert(r.plantId(), t, r);
    repo.appendEvents(id, t.events());
    audit.record(a.name(), "gate.token.open", "Token " + t.number(), null, t.vehicle(), null);
    return view(id, t);
  }

  @Transactional
  public TokenView sendToQuality(UUID id, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    s.token().sendToQuality(a, now());
    return persist(s, null, null, null);
  }

  @Transactional
  public TokenView acceptQuality(UUID id, QualityRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    s.token().acceptQuality(a, r.moisturePct(), r.foreignMatterPct(), settings.current().moistureRejectPct(), now());
    jdbc.sql("update gate_token set moisture_pct = ?, fm_pct = ?, variety = coalesce(?, variety) where id = ?").params(r.moisturePct(), r.foreignMatterPct(), r.variety(), id).update();
    audit.record(a.name(), "gate.quality.accept", "Token " + s.token().number(), null, "moisture " + r.moisturePct() + "%", null);
    return persist(s, null, null, null);
  }

  @Transactional
  public TokenView reject(UUID id, RejectRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    s.token().reject(a, r.reason(), now());
    audit.record(a.name(), "gate.token.reject", "Token " + s.token().number(), null, null, r.reason());
    return persist(s, null, null, r.reason());
  }

  /** Weighments are idempotent on the Idempotency-Key header so a retried or offline-replayed capture is applied once. */
  @Transactional
  public TokenView weigh(UUID id, WeighmentRequest r, String idempotencyKey, Authentication who) {
    var s = repo.lockForUpdate(id);
    if (!repo.claimIdempotencyKey(idempotencyKey, "token:" + id)) return view(s.id(), s.token());
    Actor a = actor(who);
    Weighment w = r.manual() ? Weighment.manual(r.mt(), r.reason(), r.deviceId()) : Weighment.live(r.mt(), r.stable(), r.deviceId());
    String kind;
    switch (s.token().stage()) {
      case GROSS_WEIGHT -> { s.token().captureGross(a, w, now()); kind = "GROSS"; }
      case TARE_WEIGHT -> { s.token().captureTare(a, w, now()); kind = "TARE"; }
      default -> throw new in.millos.domain.gate.GateRuleViolation("Token " + s.token().number() + " is not waiting for a weighment");
    }
    repo.insertWeighment(id, kind, r.mt(), r.stable(), r.manual(), r.reason(), r.deviceId(), idempotencyKey);
    audit.record(a.name(), r.manual() ? "gate.weighment.manual" : "gate.weighment." + kind.toLowerCase(), "Token " + s.token().number(), null, r.mt().toPlainString(), r.reason());
    if ("TARE".equals(kind)) {
      jdbc.sql("""
          insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, reference)
          select tenant_id, plant_id, godown, 'PADDY-' || coalesce(variety, 'UNSPECIFIED'), 'RECEIPT', ?, bags, 'Token ' || token_no from gate_token where id = ?""")
          .params(s.token().netWeightMt(), id).update();
    }
    return persist(s, null, null, null);
  }

  @Transactional
  public TokenView unload(UUID id, UnloadRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    s.token().unload(a, r.godown(), r.stack() == null ? "-" : r.stack(), r.bags(), now());
    jdbc.sql("update gate_token set bags = ? where id = ?").params(r.bags(), id).update();
    return persist(s, r.godown(), r.stack(), null);
  }

  @Transactional
  public PurchaseBill bill(UUID id, BillRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    GateToken t = s.token();
    // The bill needs both weights; refuse with the rule text instead of failing inside the calculator.
    if (t.stage() != in.millos.domain.gate.GateStage.BILLING)
      throw new in.millos.domain.gate.GateRuleViolation("Token " + t.number() + " is not ready for billing (stage " + t.stage() + ")");
    PurchaseBill b =new PurchaseBillCalculator(settings.current()).calculate(new WeighedReceipt(PurchaseType.valueOf(s.purchaseType()),
        t.grossMt(), t.tareMt(), s.bags(), r.moisturePct(), r.foreignMatterPct(), r.ratePerQuintal(), r.advanceOutstanding()));
    String billNo = (b.custodyStock() ? "JR-" : "PB-") + t.number();
    t.markBilled(a, billNo, now());
    jdbc.sql("""
        insert into purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, advance_adjusted, hamali, broker_commission, net_payable, landed_cost_per_qtl)
        values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, billNo, b.payableQuintals(), r.ratePerQuintal(), b.paddyValue(), b.advanceAdjusted(), b.hamali(), b.brokerCommission(), b.netPayableToSeller(), b.landedCostPerQuintal())
        .update();
    audit.record(a.name(), "purchase.bill.generate", billNo, null, b.netPayableToSeller().toPlainString(), null);
    persist(s, null, null, null);
    return b;
  }

  @Transactional
  public TokenView exit(UUID id, Authentication who) {
    var s = repo.lockForUpdate(id);
    s.token().exit(actor(who), now());
    return persist(s, null, null, null);
  }

  @Transactional(readOnly = true)
  public java.util.List<BoardCard> board(UUID plantId) { return repo.openBoard(plantId); }

  /** Token with its journey (events), weighments and bill, for the desk drawer. */
  @Transactional(readOnly = true)
  public java.util.Map<String, Object> detail(UUID id) {
    java.util.List<java.util.Map<String, Object>> rows = jdbc.sql("""
        select id, token_no as "tokenNo", vehicle_no as "vehicleNo", driver_name as "driverName", driver_phone as "driverPhone", party_name as party,
               purchase_type as "purchaseType", variety, bags, stage, moisture_pct as "moisturePct", fm_pct as "fmPct", godown, stack,
               reject_reason as "rejectReason", version, opened_at as "openedAt", stage_at as "stageAt"
        from gate_token where id = ?""").param(id).query().listOfRows();
    if (rows.isEmpty()) throw new GateRepository.TokenNotFound(id);
    java.util.Map<String, Object> t = new java.util.LinkedHashMap<>(rows.get(0));
    t.put("events", jdbc.sql("select event_type as type, actor, detail, occurred_at as at from gate_event where token_id = ? order by occurred_at")
        .param(id).query().listOfRows());
    t.put("weighments", jdbc.sql("select kind, kg, stable, manual, reason, device_id as \"deviceId\", captured_at as at from weighment where token_id = ? order by id")
        .param(id).query().listOfRows());
    t.put("bill", jdbc.sql("select bill_no as \"billNo\", payable_qtl as \"payableQtl\", paddy_value as \"paddyValue\", net_payable as \"netPayable\", status from purchase_bill where token_id = ?")
        .param(id).query().listOfRows().stream().findFirst().orElse(null));
    return t;
  }

  private TokenView persist(GateRepository.StoredToken s, String godown, String stack, String rejectReason) {
    repo.saveStage(s.id(), s.token(), godown, stack, rejectReason);
    repo.appendEvents(s.id(), s.token().events());
    return new TokenView(s.id(), s.token().number(), s.token().stage().name(), s.token().version() + 1, s.token().netWeightMt(), s.token().hasManualWeight());
  }

  private static TokenView view(UUID id, GateToken t) { return new TokenView(id, t.number(), t.stage().name(), t.version(), t.netWeightMt(), t.hasManualWeight()); }

  /** Desks follow from roles: the owner and mill manager act at every desk. */
  static Actor actor(Authentication who) {
    Set<String> roles = who.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).collect(java.util.stream.Collectors.toSet());
    if (roles.contains("OWNER") || roles.contains("MILL_MANAGER")) return Actor.owner(who.getName());
    EnumSet<Desk> desks = EnumSet.noneOf(Desk.class);
    if (roles.contains("GATE_WATCHMAN")) desks.add(Desk.GATE);
    if (roles.contains("QC_MANAGER")) desks.add(Desk.QUALITY);
    if (roles.contains("WEIGHBRIDGE_OPERATOR")) desks.add(Desk.WEIGHBRIDGE);
    if (roles.contains("STORE_MANAGER")) desks.add(Desk.YARD);
    if (roles.contains("PURCHASE_MANAGER") || roles.contains("ACCOUNTANT")) desks.add(Desk.OFFICE);
    return new Actor(who.getName(), desks);
  }

  private Instant now() { return Instant.now(clock); }
}
