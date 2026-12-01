package in.millos.app.gate;

import in.millos.app.audit.AuditService;
import in.millos.domain.gate.Actor;
import in.millos.domain.gate.Desk;
import in.millos.domain.gate.GateRuleViolation;
import in.millos.domain.gate.GateToken;
import in.millos.domain.gate.WeighbridgeReading;
import in.millos.domain.gate.Weighment;
import in.millos.domain.purchase.PurchaseBill;
import in.millos.domain.purchase.PurchaseBillCalculator;
import in.millos.domain.purchase.PurchaseType;
import in.millos.domain.purchase.WeighedReceipt;
import java.math.BigDecimal;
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
  private final WeighbridgeSettingsProvider weighbridge;
  private final Clock clock;

  public GateService(GateRepository repo, AuditService audit, PurchaseSettingsProvider settings, WeighbridgeSettingsProvider weighbridge, JdbcClient jdbc, Clock clock) {
    this.repo = repo; this.audit = audit; this.settings = settings; this.weighbridge = weighbridge; this.jdbc = jdbc; this.clock = clock;
  }

  /** A CMR truck brings paddy for one agreement, which must be open with allotment left; other trucks carry none. */
  private void requireCmrAgreement(OpenTokenRequest r) {
    boolean cmr = "CMR".equals(r.purchaseType());
    if (!cmr) {
      if (r.cmrAgreementId() != null) throw new GateRuleViolation("Only a CMR truck carries a CMR agreement");
      return;
    }
    if (r.cmrAgreementId() == null) throw new GateRuleViolation("Choose the CMR agreement this paddy is for");
    java.util.Map<String, Object> ag = jdbc.sql("""
        select a.status, a.paddy_allotted_mt, r.received_mt from cmr_agreement a join cmr_received r on r.agreement_id = a.id where a.id = ? for update of a""")
        .param(r.cmrAgreementId()).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new GateRuleViolation("Unknown CMR agreement " + r.cmrAgreementId()));
    in.millos.domain.cmr.CmrRules.requireCanReceive((String) ag.get("status"), (java.math.BigDecimal) ag.get("paddy_allotted_mt"), (java.math.BigDecimal) ag.get("received_mt"));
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
        select token_no from gate_token where plant_id = ? and stage not in ('EXITED','REJECTED','CANCELLED')
          and regexp_replace(upper(vehicle_no), '\\s', '', 'g') = ? limit 1""")
        .params(r.plantId(), vehicle.replace(" ", "")).query(Integer.class).optional()
        .ifPresent(open -> { throw new GateRuleViolation("Vehicle " + vehicle + " already has an open token #" + open); });
    requireCmrAgreement(r);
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

  /**
   * Weighments are idempotent on the Idempotency-Key header so a retried or offline-replayed capture is applied once.
   * A live weight must be the edge gateway's signed reading for this very token: the weight comes from the signature,
   * not from the browser. The database verifies the signature, freshness and single use again (weighment_verify).
   */
  @Transactional
  public TokenView weigh(UUID id, WeighmentRequest r, String idempotencyKey, Authentication who) {
    var s = repo.lockForUpdate(id);
    if (!repo.claimIdempotencyKey(idempotencyKey, "token:" + id)) return view(s.id(), s.token());
    Actor a = actor(who);
    Weighment w;
    WeighbridgeReading signed = null;
    if (r.manual()) {
      if (r.mt() == null) throw new GateRuleViolation("Enter the weight for a manual entry");
      w = Weighment.manual(r.mt(), r.reason(), r.deviceId() == null ? "MANUAL" : r.deviceId());
    } else if (r.reading() != null) {
      var x = r.reading();
      signed = new WeighbridgeReading(x.device(), x.token(), x.kg(), x.signedAt(), x.nonce());
      if (!id.toString().equals(x.token())) throw new GateRuleViolation("This weighbridge reading was taken for another token");
      signed.requireFresh(now(), weighbridge.maxReadingAgeSeconds());
      w = Weighment.live(BigDecimal.valueOf(x.kg()).movePointLeft(3), true, x.device());
    } else if (weighbridge.requireSignedReadings()) {
      throw new GateRuleViolation("Capture the weight from the weighbridge indicator (signed reading), or enter it manually with a reason");
    } else {
      if (r.mt() == null || r.deviceId() == null) throw new GateRuleViolation("Weight and weighbridge are required");
      w = Weighment.live(r.mt(), r.stable(), r.deviceId());
    }
    String kind;
    switch (s.token().stage()) {
      case GROSS_WEIGHT -> { s.token().captureGross(a, w, now()); kind = "GROSS"; }
      case TARE_WEIGHT -> { s.token().captureTare(a, w, now()); kind = "TARE"; }
      default -> throw new GateRuleViolation("Token " + s.token().number() + " is not waiting for a weighment");
    }
    if (signed != null) repo.insertWeighment(id, kind, w.mt(), true, false, null, w.deviceId(), idempotencyKey, r.reading().signature(), signed.epochSecond(), signed.nonce());
    else repo.insertWeighment(id, kind, w.mt(), w.stable(), w.manual(), w.reason(), w.deviceId(), idempotencyKey);
    audit.record(a.name(), w.manual() ? "gate.weighment.manual" : "gate.weighment." + kind.toLowerCase(), "Token " + s.token().number(), null,
        w.mt().toPlainString() + (signed != null ? " signed " + signed.deviceId() : ""), w.reason());
    if ("TARE".equals(kind)) {
      jdbc.sql("""
          insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, reference)
          select tenant_id, plant_id, godown,
                 case when purchase_type in ('CMR','JOB_WORK') then 'CUSTODY-PADDY-' else 'PADDY-' end || coalesce(variety, 'UNSPECIFIED'),
                 'RECEIPT', ?, bags, 'Token ' || token_no from gate_token where id = ?""")
          .params(s.token().netWeightMt(), id).update();
    }
    return persist(s, null, null, null);
  }

  /** Maker-checker: the owner or mill manager signs off a manual weight entered by someone else. */
  @Transactional
  public TokenView approveManualWeight(UUID id, ApproveRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    String enteredBy = s.token().manualEnteredBy();
    s.token().approveManualWeight(a, r == null ? null : r.note(), now());
    audit.record(a.name(), "gate.weighment.manual.approve", "Token " + s.token().number(), enteredBy, a.name(), r == null ? null : r.note());
    repo.saveStage(s.id(), s.token(), null, null, null, null, a.name());
    repo.appendEvents(s.id(), s.token().events());
    return new TokenView(s.id(), s.token().number(), s.token().stage().name(), s.token().version() + 1, s.token().netWeightMt(), s.token().hasManualWeight(), false);
  }

  /** An approver cancels a load that will not complete, before any stock was posted. */
  @Transactional
  public TokenView cancel(UUID id, CancelRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    String before = s.token().stage().name();
    s.token().cancel(a, r.reason(), now());
    audit.record(a.name(), "gate.token.cancel", "Token " + s.token().number(), before, "CANCELLED", r.reason());
    repo.saveStage(s.id(), s.token(), null, null, null, r.reason(), null);
    repo.appendEvents(s.id(), s.token().events());
    return view(s.id(), s.token());
  }

  @Transactional
  public TokenView unload(UUID id, UnloadRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    s.token().unload(a, r.godown(), r.stack() == null ? "-" : r.stack(), r.bags(), now());
    jdbc.sql("update gate_token set bags = ? where id = ?").params(r.bags(), id).update();
    return persist(s, r.godown(), r.stack(), null);
  }

  /**
   * The bill uses the lab's moisture and foreign matter stored on the token (never values retyped at billing), and a
   * bill number scoped to the plant so two units of one mill never collide.
   */
  @Transactional
  public PurchaseBill bill(UUID id, BillRequest r, Authentication who) {
    var s = repo.lockForUpdate(id); Actor a = actor(who);
    GateToken t = s.token();
    if (t.stage() != in.millos.domain.gate.GateStage.BILLING)
      throw new GateRuleViolation("Token " + t.number() + " is not ready for billing (stage " + t.stage() + ")");
    if (s.moisturePct() == null || s.fmPct() == null) throw new GateRuleViolation("Token " + t.number() + " has no quality result from the lab");
    PurchaseBill b = new PurchaseBillCalculator(settings.current()).calculate(new WeighedReceipt(PurchaseType.valueOf(s.purchaseType()),
        t.grossMt(), t.tareMt(), s.bags(), s.moisturePct(), s.fmPct(), r.ratePerQuintal(), r.advanceOutstanding()));
    String billNo = (b.custodyStock() ? "JR-" : "PB-") + s.plantCode() + "-" + t.number();
    t.markBilled(a, billNo, now());
    jdbc.sql("""
        insert into purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, advance_adjusted, hamali, broker_commission, net_payable,
                                  landed_cost_per_qtl, moisture_pct, fm_pct, plant_id)
        values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, billNo, b.payableQuintals(), b.custodyStock() ? java.math.BigDecimal.ZERO : r.ratePerQuintal(), b.paddyValue(), b.advanceAdjusted(), b.hamali(),
            b.brokerCommission(), b.netPayableToSeller(), b.landedCostPerQuintal(), s.moisturePct(), s.fmPct(), s.plantId())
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
               reject_reason as "rejectReason", version, opened_at as "openedAt", stage_at as "stageAt",
               manual_pending as "manualPending", cancel_reason as "cancelReason"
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
    return new TokenView(s.id(), s.token().number(), s.token().stage().name(), s.token().version() + 1, s.token().netWeightMt(), s.token().hasManualWeight(), s.token().manualPendingApproval());
  }

  private static TokenView view(UUID id, GateToken t) { return new TokenView(id, t.number(), t.stage().name(), t.version(), t.netWeightMt(), t.hasManualWeight(), t.manualPendingApproval()); }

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
