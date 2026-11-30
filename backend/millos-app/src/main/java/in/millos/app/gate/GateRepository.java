package in.millos.app.gate;

import in.millos.app.tenancy.TenantContext;
import in.millos.domain.gate.GateEvent;
import in.millos.domain.gate.GateStage;
import in.millos.domain.gate.GateToken;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Persists gate tokens. Row-level security scopes every statement to the tenant; tenant_id is still written explicitly. */
@Repository
public class GateRepository {
  private final JdbcClient jdbc;
  public GateRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

  public UUID insert(UUID plantId, GateToken t, OpenTokenRequest r) {
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into gate_token(id, tenant_id, plant_id, token_no, vehicle_no, temp_vehicle, driver_name, driver_phone, party_name, purchase_type, variety, bags, stage, cmr_agreement_id)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, plantId, t.number(), t.vehicle(), r.tempVehicle(), r.driverName(), r.driverPhone(), t.party(), r.purchaseType(), r.variety(), r.bags(), t.stage().name(), r.cmrAgreementId())
        .update();
    return id;
  }

  /**
   * Must run inside the transaction that inserts the token. The advisory lock (released at commit) serialises number
   * allocation per plant; without it, simultaneous opens read the same max and all but one fail on the unique key.
   */
  public int nextTokenNumber(UUID plantId) {
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('gate_token_no:' || ?::text, 0))").param(plantId).query().singleRow();
    return jdbc.sql("select coalesce(max(token_no), 1000) + 1 from gate_token where plant_id = ?").param(plantId).query(Integer.class).single();
  }

  public StoredToken lockForUpdate(UUID id) {
    return jdbc.sql("""
        select t.id, t.token_no, t.vehicle_no, t.party_name, t.purchase_type, t.stage, t.version, t.bags, t.plant_id, p.code as plant_code,
          t.moisture_pct, t.fm_pct, t.manual_pending, t.manual_entered_by,
          (select kg from weighment w where w.token_id = t.id and w.kind = 'GROSS' order by id desc limit 1) as gross_kg,
          (select kg from weighment w where w.token_id = t.id and w.kind = 'TARE' order by id desc limit 1) as tare_kg,
          exists(select 1 from weighment w where w.token_id = t.id and w.manual) as manual
        from gate_token t join plant p on p.id = t.plant_id where t.id = ? for update of t""")
        .param(id)
        .query((rs, n) -> new StoredToken(rs.getObject("id", UUID.class),
            GateToken.restore(rs.getInt("token_no"), rs.getString("vehicle_no"), rs.getString("party_name"), GateStage.valueOf(rs.getString("stage")),
                kgToMt(rs.getObject("gross_kg", Long.class)), kgToMt(rs.getObject("tare_kg", Long.class)), rs.getBoolean("manual"),
                rs.getBoolean("manual_pending"), rs.getString("manual_entered_by"), rs.getLong("version")),
            rs.getString("purchase_type"), rs.getInt("bags"), rs.getObject("plant_id", UUID.class), rs.getString("plant_code"),
            rs.getBigDecimal("moisture_pct"), rs.getBigDecimal("fm_pct")))
        .optional().orElseThrow(() -> new TokenNotFound(id));
  }

  public void saveStage(UUID id, GateToken t, String godown, String stack, String rejectReason) { saveStage(id, t, godown, stack, rejectReason, null, null); }

  /** Saves the stage under the optimistic version, together with the manual-weight approval state and any cancellation reason. */
  public void saveStage(UUID id, GateToken t, String godown, String stack, String rejectReason, String cancelReason, String approvedBy) {
    int n = jdbc.sql("""
        update gate_token set stage = ?, godown = coalesce(?, godown), stack = coalesce(?, stack), reject_reason = coalesce(?, reject_reason),
          cancel_reason = coalesce(?, cancel_reason), manual_pending = ?, manual_entered_by = ?, manual_approved_by = coalesce(?, manual_approved_by),
          version = version + 1, stage_at = now() where id = ? and version = ?""")
        .params(t.stage().name(), godown, stack, rejectReason, cancelReason, t.manualPendingApproval(), t.manualEnteredBy(), approvedBy, id, t.version()).update();
    if (n != 1) throw new OptimisticLockingFailureException("Token " + t.number() + " was changed by another desk; reload and retry");
  }

  public void appendEvents(UUID tokenId, List<GateEvent> events) {
    for (GateEvent e : events) {
      jdbc.sql("insert into gate_event(tenant_id, token_id, event_type, actor, detail, occurred_at) values (current_tenant(), ?, ?, ?, ?, ?)")
          .params(tokenId, e.type(), e.actor(), e.detail(), java.sql.Timestamp.from(e.at())).update();
    }
  }

  public void insertWeighment(UUID tokenId, String kind, BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId, String idempotencyKey) {
    insertWeighment(tokenId, kind, mt, stable, manual, reason, deviceId, idempotencyKey, null, null, null);
  }

  /** The database verifies the signature, freshness and single use of a signed reading (trigger weighment_verify). */
  public void insertWeighment(UUID tokenId, String kind, BigDecimal mt, boolean stable, boolean manual, String reason, String deviceId, String idempotencyKey,
                              String signature, Long signedEpoch, String nonce) {
    jdbc.sql("""
        insert into weighment(tenant_id, token_id, kind, kg, stable, manual, reason, device_id, idempotency_key, signature, signed_epoch, nonce)
        values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(tokenId, kind, mt.multiply(BigDecimal.valueOf(1000)).setScale(0, RoundingMode.HALF_UP).longValueExact(), stable, manual, reason, deviceId, idempotencyKey,
            signature, signedEpoch, nonce)
        .update();
  }

  public List<BoardCard> openBoard(UUID plantId) {
    return jdbc.sql("""
        select id, token_no, vehicle_no, party_name, purchase_type, variety, bags, stage, extract(epoch from now() - stage_at)::int / 60 as waiting_minutes
        from gate_token where plant_id = ? and stage not in ('EXITED','REJECTED','CANCELLED') order by stage_at""")
        .param(plantId)
        .query((rs, n) -> new BoardCard(rs.getObject("id", UUID.class), rs.getInt("token_no"), rs.getString("vehicle_no"), rs.getString("party_name"),
            rs.getString("purchase_type"), rs.getString("variety"), rs.getInt("bags"), rs.getString("stage"), rs.getInt("waiting_minutes")))
        .list();
  }

  public boolean claimIdempotencyKey(String key, String ref) {
    if (key == null || key.isBlank()) return true;
    return Boolean.TRUE.equals(jdbc.sql("select sync_claim(?, ?)").params(key, ref).query(Boolean.class).single());
  }

  static BigDecimal kgToMt(Long kg) { return kg == null ? null : BigDecimal.valueOf(kg).divide(BigDecimal.valueOf(1000), 3, RoundingMode.UNNECESSARY); }

  public record StoredToken(UUID id, GateToken token, String purchaseType, int bags, UUID plantId, String plantCode, BigDecimal moisturePct, BigDecimal fmPct) {}

  public static class TokenNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public TokenNotFound(UUID id) { super("Gate token " + id + " not found for tenant " + TenantContext.current().orElse(null)); }
  }
}
