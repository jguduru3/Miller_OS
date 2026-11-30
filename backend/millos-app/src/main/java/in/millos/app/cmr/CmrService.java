package in.millos.app.cmr;

import in.millos.app.audit.AuditService;
import in.millos.domain.cmr.CmrControlTower;
import in.millos.domain.cmr.CmrObligation;
import in.millos.domain.cmr.CmrPosition;
import in.millos.domain.cmr.CmrRuleViolation;
import in.millos.domain.cmr.CmrRules;
import in.millos.domain.sales.VehicleNumber;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Custom milling for the government, end to end. Paddy received on an agreement is what its trucks weighed (plus any
 * opening balance); rice owed is that at the agreed outturn; deliveries leave custody stock under the depot's
 * acknowledgement note, with fortified kernels at the scheme ratio, from QC-released lots, never beyond what is owed; the
 * depot accepts or rejects each note once, and rejected rice comes back to stock to go again as a re-delivery.
 */
@Service
public class CmrService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;
  private final CmrControlTower tower = new CmrControlTower();

  public CmrService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record AgreementRisk(UUID agreementId, String season, String agency, String riceType, CmrObligation obligation, CmrPosition position) {}
  public record AgreementRequest(String season, String agency, String riceType, BigDecimal paddyAllottedMt, BigDecimal outturnPct,
                                 BigDecimal frkRiceKgPerKernelKg, BigDecimal frkTolerancePct, LocalDate deadline, BigDecimal openingReceivedMt) {}
  public record DeliveryRequest(UUID agreementId, UUID plantId, String ackNo, String depot, String lorryNo, Integer bags, BigDecimal riceMt,
                                String location, String item, UUID lotId, BigDecimal frkKg, String frkLocation, LocalDate deliveredOn, UUID redeliveryOf) {}
  public record ResultRequest(String result, String reason) {}

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }

  // ---------------------------------------------------------------- positions

  /** One row per agreement: obligation, progress, pace and projected shortfall (kept for existing callers). */
  @Transactional(readOnly = true)
  public List<AgreementRisk> controlTower() {
    BigDecimal paddyCapacity = jdbc.sql("select coalesce(sum(capacity_mt_per_day),0) from plant").query(BigDecimal.class).single();
    LocalDate today = today();
    return jdbc.sql("""
        select a.id, a.season, a.agency, a.rice_type, r.received_mt, a.outturn_pct, a.deadline,
               coalesce((select sum(k.rice_mt) from cmr_ack k where k.agreement_id = a.id and k.result = 'ACCEPTED'), 0) as delivered
        from cmr_agreement a join cmr_received r on r.agreement_id = a.id where a.status = 'OPEN' order by a.deadline""")
        .query((rs, n) -> {
          BigDecimal outturn = rs.getBigDecimal("outturn_pct");
          BigDecimal riceCapacity = paddyCapacity.multiply(outturn).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
          CmrObligation o = new CmrObligation(rs.getBigDecimal("received_mt"), outturn, rs.getBigDecimal("delivered"), rs.getDate("deadline").toLocalDate(), riceCapacity);
          return new AgreementRisk(rs.getObject("id", UUID.class), rs.getString("season"), rs.getString("agency"), rs.getString("rice_type"), o, tower.assess(o, today));
        }).list();
  }

  /** Agreements with everything the CMR screen shows: allotment, received, owed, accepted, at the depot, balance and risk. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> agreements() {
    Map<UUID, AgreementRisk> risk = new LinkedHashMap<>();
    controlTower().forEach(a -> risk.put(a.agreementId(), a));
    return jdbc.sql("""
        select a.id, a.season, a.agency, a.rice_type as "riceType", a.paddy_allotted_mt as "allottedMt", a.outturn_pct as "outturnPct",
               a.frk_rice_kg_per_kernel_kg as "frkRatio", a.frk_tolerance_pct as "frkTolerancePct", a.deadline, a.status, a.close_reason as "closeReason",
               r.received_mt as "receivedMt",
               coalesce((select sum(k.rice_mt) from cmr_ack k where k.agreement_id = a.id and k.result = 'ACCEPTED'), 0) as "acceptedMt",
               coalesce((select sum(k.rice_mt) from cmr_ack k where k.agreement_id = a.id and k.result = 'PENDING'), 0) as "pendingMt",
               (select count(*) from cmr_ack k where k.agreement_id = a.id and k.result = 'REJECTED'
                  and not exists (select 1 from cmr_ack x where x.redelivery_of = k.id)) as "rejectedToRedeliver"
        from cmr_agreement a join cmr_received r on r.agreement_id = a.id order by a.status desc, a.deadline""").query().listOfRows().stream().map(row -> {
          Map<String, Object> m = new LinkedHashMap<>(row);
          BigDecimal due = CmrRules.riceDue((BigDecimal) row.get("receivedMt"), (BigDecimal) row.get("outturnPct"));
          m.put("riceDueMt", due);
          m.put("balanceMt", due.subtract((BigDecimal) row.get("acceptedMt")).max(BigDecimal.ZERO));
          AgreementRisk ar = risk.get((UUID) row.get("id"));
          if (ar != null) { m.put("risk", ar.position().risk().name()); m.put("daysLeft", ar.position().daysLeft()); m.put("requiredPaceMtPerDay", ar.position().requiredPaceMtPerDay());
            m.put("projectedShortfallMt", ar.position().projectedShortfallMt()); }
          return m;
        }).toList();
  }

  // ---------------------------------------------------------------- agreements

  @Transactional
  public Map<String, Object> createAgreement(AgreementRequest r, Authentication who) {
    CmrRules.Agreement a = new CmrRules.Agreement(trim(r.season()), trim(r.agency()), r.riceType() == null ? null : r.riceType().trim().toUpperCase(),
        r.paddyAllottedMt(), r.outturnPct(), r.frkRiceKgPerKernelKg(), r.deadline());
    BigDecimal opening = r.openingReceivedMt() == null ? BigDecimal.ZERO : r.openingReceivedMt();
    if (opening.signum() < 0 || opening.compareTo(a.paddyAllottedMt()) > 0) throw new CmrRuleViolation("Paddy already received must be between 0 and the allotment");
    BigDecimal tol = r.frkTolerancePct() == null ? CmrRules.DEFAULT_FRK_TOLERANCE_PCT : r.frkTolerancePct();
    if (tol.signum() < 0 || tol.compareTo(BigDecimal.valueOf(20)) > 0) throw new CmrRuleViolation("FRK tolerance must be between 0% and 20%");
    if (jdbc.sql("select count(*) from cmr_agreement where status = 'OPEN' and season = ? and agency = ? and rice_type = ?").params(a.season(), a.agency(), a.riceType()).query(Long.class).single() > 0)
      throw new CmrRuleViolation("There is already an open " + a.riceType().toLowerCase() + " rice agreement with " + a.agency() + " for " + a.season());
    String state = jdbc.sql("select state_code from tenant where id = current_tenant()").query(String.class).optional().filter(s -> s != null).orElse("00");
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into cmr_agreement(id, tenant_id, state_code, season, agency, rice_type, paddy_allotted_mt, outturn_pct, frk_rice_kg_per_kernel_kg, frk_tolerance_pct, deadline, paddy_received_mt, created_by)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, state, a.season(), a.agency(), a.riceType(), a.paddyAllottedMt(), a.outturnPct(), a.frkRiceKgPerKernelKg(), tol, Date.valueOf(a.deadline()), opening, who.getName()).update();
    audit.record(who.getName(), "cmr.agreement.create", a.season() + " · " + a.agency() + " · " + a.riceType(), null, a.paddyAllottedMt().toPlainString() + " MT at " + a.outturnPct().toPlainString() + "%", null);
    return Map.of("id", id);
  }

  /** Closing with rice still owed needs a reason (the agency settled the difference, or the allotment was cut). */
  @Transactional
  public Map<String, Object> closeAgreement(UUID id, String reason, Authentication who) {
    Map<String, Object> a = agreements().stream().filter(x -> id.equals(x.get("id"))).findFirst().orElseThrow(() -> new CmrNotFound("CMR agreement " + id + " not found"));
    if (!"OPEN".equals(a.get("status"))) throw new CmrRuleViolation("This agreement is already closed");
    if (((BigDecimal) a.get("pendingMt")).signum() > 0) throw new CmrRuleViolation("Record the depot's result for every note before closing");
    BigDecimal balance = (BigDecimal) a.get("balanceMt");
    if (balance.signum() > 0 && (reason == null || reason.trim().length() < 10))
      throw new CmrRuleViolation(balance.stripTrailingZeros().toPlainString() + " MT is still owed; give the reason for closing (at least 10 characters)");
    jdbc.sql("update cmr_agreement set status = 'CLOSED', closed_by = ?, closed_at = now(), close_reason = ? where id = ?")
        .params(who.getName(), reason == null || reason.isBlank() ? null : reason.trim(), id).update();
    audit.record(who.getName(), "cmr.agreement.close", a.get("season") + " · " + a.get("agency"), "OPEN", "CLOSED", reason == null || reason.isBlank() ? null : reason.trim());
    return Map.of("id", id, "status", "CLOSED");
  }

  // ---------------------------------------------------------------- deliveries and depot results

  @Transactional
  public Map<String, Object> deliver(DeliveryRequest r, Authentication who) {
    Map<String, Object> a = jdbc.sql("""
        select a.status, a.outturn_pct, a.frk_rice_kg_per_kernel_kg, a.frk_tolerance_pct, r.received_mt from cmr_agreement a join cmr_received r on r.agreement_id = a.id
        where a.id = ? for update of a""").param(r.agreementId()).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new CmrNotFound("CMR agreement " + r.agreementId() + " not found"));
    if (!"OPEN".equals(a.get("status"))) throw new CmrRuleViolation("This CMR agreement is closed");
    String ack = trim(r.ackNo());
    if (ack == null) throw new CmrRuleViolation("Give the acknowledgement (ACK) number from the depot");
    // A note submitted twice is the likeliest mistake: say so before anything else.
    if (jdbc.sql("select count(*) from cmr_ack where ack_no = ?").param(ack).query(Long.class).single() > 0) throw new CmrRuleViolation("Acknowledgement " + ack + " is already recorded");
    if (trim(r.depot()) == null) throw new CmrRuleViolation("Give the depot");
    String lorry = VehicleNumber.normalise(r.lorryNo());
    if (r.bags() == null || r.bags() <= 0) throw new CmrRuleViolation("Give the number of bags");
    LocalDate on = r.deliveredOn() == null ? today() : r.deliveredOn();
    if (on.isAfter(today())) throw new CmrRuleViolation("A delivery cannot be dated in the future");
    String item = trim(r.item());
    if (item == null || !item.toUpperCase().startsWith("CUSTODY-RICE-")) throw new CmrRuleViolation("CMR rice is delivered from custody rice stock (CUSTODY-RICE-…)");
    if (trim(r.location()) == null) throw new CmrRuleViolation("Choose where the rice is loaded from");
    if (r.lotId() == null) throw new CmrRuleViolation("Choose the lot, so QC release and traceability are kept");
    if (r.redeliveryOf() != null) {
      Map<String, Object> rej = jdbc.sql("select result, agreement_id, (select count(*) from cmr_ack x where x.redelivery_of = k.id) as again from cmr_ack k where id = ?")
          .param(r.redeliveryOf()).query().listOfRows().stream().findFirst().orElseThrow(() -> new CmrNotFound("Note " + r.redeliveryOf() + " not found"));
      if (!r.agreementId().equals(rej.get("agreement_id"))) throw new CmrRuleViolation("The re-delivery must be on the same agreement as the rejected note");
      CmrRules.requireRedeliveryOf((String) rej.get("result"), ((Number) rej.get("again")).longValue() > 0);
    }
    BigDecimal due = CmrRules.riceDue((BigDecimal) a.get("received_mt"), (BigDecimal) a.get("outturn_pct"));
    BigDecimal out = jdbc.sql("select coalesce(sum(rice_mt), 0) from cmr_ack where agreement_id = ? and result in ('ACCEPTED','PENDING')").param(r.agreementId()).query(BigDecimal.class).single();
    CmrRules.requireWithinDue(r.riceMt(), due, out);
    CmrRules.requireFrkBlend(r.riceMt(), r.frkKg(), (BigDecimal) a.get("frk_rice_kg_per_kernel_kg"), (BigDecimal) a.get("frk_tolerance_pct"));
    if (r.frkKg() != null && r.frkKg().signum() > 0 && trim(r.frkLocation()) == null) throw new CmrRuleViolation("Choose where the FRK kernels are taken from");

    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into cmr_ack(id, tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, frk_kg, delivered_on, plant_id, location, item, lot_id, frk_location, created_by, redelivery_of)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, r.agreementId(), ack, trim(r.depot()), lorry, r.bags(), r.riceMt(), r.frkKg(), Date.valueOf(on), r.plantId(), trim(r.location()), item, r.lotId(),
            trim(r.frkLocation()), who.getName(), r.redeliveryOf()).update();
    String lotNo = jdbc.sql("select lot_no from production_lot where id = ?").param(r.lotId()).query(String.class).optional().orElse(null);
    jdbc.sql("insert into stock_ledger(tenant_id, plant_id, location, item, lot_ref, movement, qty_mt, bags, reference) values (current_tenant(), ?, ?, ?, ?, 'DISPATCH', ?, ?, ?)")
        .params(r.plantId(), trim(r.location()), item, lotNo, r.riceMt().negate(), -r.bags(), "CMR " + ack).update();
    if (r.frkKg() != null && r.frkKg().signum() > 0)
      jdbc.sql("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values (current_tenant(), ?, ?, 'FRK', 'CONSUMPTION', ?, ?)")
          .params(r.plantId(), trim(r.frkLocation()), r.frkKg().divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP).negate(), "Blended into CMR " + ack).update();
    audit.record(who.getName(), "cmr.deliver", ack, lotNo, r.riceMt().toPlainString() + " MT · " + lorry + (r.redeliveryOf() != null ? " (re-delivery)" : ""), null);
    return Map.of("id", id, "ackNo", ack, "result", "PENDING");
  }

  /** The depot's result, once. Rejected rice comes back into the stock it left from, to be re-delivered. */
  @Transactional
  public Map<String, Object> recordResult(UUID ackId, ResultRequest r, Authentication who) {
    Map<String, Object> k = jdbc.sql("select ack_no, result, plant_id, location, item, rice_mt, bags, lot_id from cmr_ack where id = ? for update").param(ackId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new CmrNotFound("Note " + ackId + " not found"));
    String result = r.result() == null ? null : r.result().trim().toUpperCase();
    CmrRules.requireResult((String) k.get("result"), result, r.reason());
    jdbc.sql("update cmr_ack set result = ?, result_reason = ?, result_by = ?, result_at = now() where id = ?")
        .params(result, r.reason() == null || r.reason().isBlank() ? null : r.reason().trim(), who.getName(), ackId).update();
    if ("REJECTED".equals(result) && k.get("location") != null) {
      String lotNo = k.get("lot_id") == null ? null : jdbc.sql("select lot_no from production_lot where id = ?").param(k.get("lot_id")).query(String.class).optional().orElse(null);
      jdbc.sql("insert into stock_ledger(tenant_id, plant_id, location, item, lot_ref, movement, qty_mt, bags, reference) values (current_tenant(), ?, ?, ?, ?, 'RECEIPT', ?, ?, ?)")
          .params(k.get("plant_id"), k.get("location"), k.get("item"), lotNo, k.get("rice_mt"), k.get("bags"), "Rejected at depot: CMR " + k.get("ack_no")).update();
    }
    audit.record(who.getName(), "cmr.result." + result.toLowerCase(), (String) k.get("ack_no"), "PENDING", result, "REJECTED".equals(result) ? r.reason().trim() : null);
    return Map.of("id", ackId, "result", result);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> deliveries(UUID agreementId) {
    return jdbc.sql("""
        select k.id, k.ack_no as "ackNo", k.depot, k.lorry_no as "lorryNo", k.bags, k.rice_mt as "riceMt", k.frk_kg as "frkKg", k.delivered_on as "deliveredOn",
               k.result, k.result_reason as "resultReason", k.result_by as "resultBy", k.item, k.location, l.lot_no as "lotNo", k.created_by as "createdBy",
               (select x.ack_no from cmr_ack x where x.redelivery_of = k.id) as "redeliveredAs", (select x.ack_no from cmr_ack x where x.id = k.redelivery_of) as "redeliveryOfAck"
        from cmr_ack k left join production_lot l on l.id = k.lot_id where k.agreement_id = ? order by k.delivered_on desc, k.ack_no desc limit 500""")
        .param(agreementId).query().listOfRows();
  }

  private static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

  public static class CmrNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public CmrNotFound(String message) { super(message); }
  }
}
