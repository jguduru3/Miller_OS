package in.millos.app.gate;

import static in.millos.app.Harness.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.audit.AuditService;
import in.millos.domain.gate.GateRuleViolation;
import in.millos.domain.gate.WeighbridgeReading;
import in.millos.domain.purchase.PurchaseBill;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Paddy intake through the real GateService: signed readings, maker-checker, cancellation, bill from lab values. */
public final class GateScenario {
  static final Auth WATCH = new Auth("ram", "GATE_WATCHMAN"), LAB = new Auth("lab", "QC_MANAGER"), WB = new Auth("sukhdev", "WEIGHBRIDGE_OPERATOR"),
      YARD = new Auth("baldev", "STORE_MANAGER"), OFFICE = new Auth("neha", "PURCHASE_MANAGER"), OWNER = new Auth("shalender", "OWNER");
  static byte[] key;
  static GateService gate;

  static String signed(UUID token, long kg) { return null; }

  static WeighmentRequest live(UUID token, long kg, long at, String nonce) {
    String sig = new WeighbridgeReading("WB-1", token.toString(), kg, at, nonce).sign(key);
    return new WeighmentRequest(null, true, false, null, null, new WeighmentRequest.SignedReading("WB-1", token.toString(), kg, at, nonce, sig));
  }
  static WeighmentRequest live(UUID token, long kg) { return live(token, kg, Instant.now().getEpochSecond(), UUID.randomUUID().toString()); }

  /** For other scenarios: open a token of the given purchase type (and CMR agreement) through the real GateService. */
  public static UUID openToken(UUID plant, String vehicle, String purchaseType, UUID cmrAgreement) {
    if (gate == null) gate = new GateService(new GateRepository(new JdbcClient()), new AuditService(new JdbcClient()), new PurchaseSettingsProvider(new JdbcClient(), new com.fasterxml.jackson.databind.ObjectMapper()),
        new WeighbridgeSettingsProvider(new JdbcClient(), new com.fasterxml.jackson.databind.ObjectMapper()), new JdbcClient(), Clock.systemUTC());
    return tx(() -> gate.open(new OpenTokenRequest(plant, vehicle, false, "Raju", "9876543210", "Civil Supplies", purchaseType, "1121", 400, cmrAgreement), WATCH)).id();
  }

  static UUID open(UUID plant, String vehicle) {
    return tx(() -> gate.open(new OpenTokenRequest(plant, vehicle, false, "Ramulu", "9876543210", "Gurpreet Singh", "DIRECT", "1121", 610, null), WATCH)).id();
  }
  static void toGross(UUID id) {
    tx(() -> gate.sendToQuality(id, WATCH));
    tx(() -> gate.acceptQuality(id, new QualityRequest(new BigDecimal("17.4"), new BigDecimal("0.7"), null), LAB));
  }

  public static void run(UUID plant) {
    System.out.println("\n## Gate & purchase (real GateService)");
    JdbcClient jdbc = new JdbcClient();
    ObjectMapper json = new ObjectMapper();
    gate = new GateService(new GateRepository(jdbc), new AuditService(jdbc), new PurchaseSettingsProvider(jdbc, json), new WeighbridgeSettingsProvider(jdbc, json), jdbc, Clock.systemUTC());
    key = HexFormat.of().parseHex(tx(() -> jdbc.sql("select device_register(?, 'WB-1')").param(plant).query(String.class).single()));
    ok("weighbridge registered, 32-byte key issued once", key.length == 32);

    UUID t = open(plant, "PB 10 AB " + (1000 + (int) (Math.random() * 8999)));
    toGross(t);
    refused("weight typed by the browser (unsigned) refused", GateRuleViolation.class, "signed reading",
        () -> gate.weigh(t, new WeighmentRequest(new BigDecimal("30.2"), true, false, null, "WB-1"), null, WB));
    WeighmentRequest tampered = live(t, 30200);
    WeighmentRequest bad = new WeighmentRequest(null, true, false, null, null, new WeighmentRequest.SignedReading("WB-1", t.toString(), 40200L,
        tampered.reading().signedAt(), tampered.reading().nonce(), tampered.reading().signature()));
    refused("tampered weight refused by the database", DataIntegrityViolationException.class, "signature does not match", () -> gate.weigh(t, bad, null, WB));
    refused("reading signed for another token refused", GateRuleViolation.class, "another token", () -> gate.weigh(t, live(UUID.randomUUID(), 30200), null, WB));
    refused("stale reading refused", GateRuleViolation.class, "too old", () -> gate.weigh(t, live(t, 30200, Instant.now().getEpochSecond() - 3600, "stale-nonce-1"), null, WB));

    WeighmentRequest gross = live(t, 30200);
    TokenView g = tx(() -> gate.weigh(t, gross, "wb:" + t + ":g", WB));
    ok("signed gross captured -> UNLOADING", "UNLOADING".equals(g.stage()));
    ok("the weighbridge that signed it is now marked as seen", tx(() -> jdbc.sql("select last_seen_at is not null from device where code = 'WB-1'").query(Boolean.class).single()));
    TokenView again = tx(() -> gate.weigh(t, gross, "wb:" + t + ":g", WB));
    ok("same capture replayed with its key is a no-op", "UNLOADING".equals(again.stage())
        && tx(() -> jdbc.sql("select count(*) from weighment where token_id = ?").param(t).query(Long.class).single()) == 1L);
    tx(() -> gate.unload(t, new UnloadRequest("Silo 1", "S-1", 610), YARD));
    refused("tare heavier than gross refused", GateRuleViolation.class, "lower than gross", () -> gate.weigh(t, live(t, 31000), null, WB));
    TokenView tare = tx(() -> gate.weigh(t, live(t, 10050), null, WB));
    ok("tare captured, net 20.150 MT", new BigDecimal("20.150").compareTo(tare.netMt()) == 0);
    PurchaseBill b = tx(() -> gate.bill(t, new BillRequest(new BigDecimal("4420"), BigDecimal.ZERO, new BigDecimal("12"), BigDecimal.ZERO), OFFICE));
    ok("bill uses the lab's 17.4% / 0.7%, not the 12% typed at billing (196.74 qtl, Rs 869,590.80)",
        new BigDecimal("196.74").compareTo(b.payableQuintals()) == 0 && new BigDecimal("869590.80").compareTo(b.paddyValue()) == 0);
    String billNo = tx(() -> jdbc.sql("select bill_no from purchase_bill where token_id = ?").param(t).query(String.class).single());
    ok("bill number is plant-scoped (" + billNo + ")", billNo.startsWith("PB-U1-"));
    ok("paddy received into stock: 20.150 MT in Silo 1",
        new BigDecimal("20.150").compareTo(tx(() -> jdbc.sql("select qty_mt from stock_balance where location = 'Silo 1' and item = 'PADDY-1121'").query(BigDecimal.class).single())) == 0);
    tx(() -> gate.exit(t, WATCH));

    // Manual weight: waits for a second person.
    UUID m = open(plant, "PB 10 MW " + (1000 + (int) (Math.random() * 8999)));
    toGross(m);
    refused("manual weight without a reason refused", GateRuleViolation.class, "needs a reason",
        () -> gate.weigh(m, new WeighmentRequest(new BigDecimal("30.2"), false, true, " ", "WB-1"), null, WB));
    TokenView mg = tx(() -> gate.weigh(m, new WeighmentRequest(new BigDecimal("30.2"), false, true, "Indicator display fault", "WB-1"), null, WB));
    ok("manual gross is pending approval", mg.manualPendingApproval());
    tx(() -> gate.unload(m, new UnloadRequest("Silo 1", null, 610), YARD));
    tx(() -> gate.weigh(m, live(m, 10050), null, WB));
    refused("bill blocked while manual weight is unapproved", GateRuleViolation.class, "waiting for approval",
        () -> gate.bill(m, new BillRequest(new BigDecimal("4420"), BigDecimal.ZERO, null, null), OFFICE));
    refused("the weighbridge operator cannot approve", GateRuleViolation.class, "Only the owner", () -> gate.approveManualWeight(m, new ApproveRequest(null), WB));
    tx(() -> gate.approveManualWeight(m, new ApproveRequest("Matches printout"), OWNER));
    ok("approved by the owner; approver recorded", "shalender".equals(tx(() -> jdbc.sql("select manual_approved_by from gate_token where id = ?").param(m).query(String.class).single())));
    PurchaseBill mb = tx(() -> gate.bill(m, new BillRequest(new BigDecimal("4420"), BigDecimal.ZERO, null, null), OFFICE));
    ok("bill after approval", mb.payableQuintals().signum() > 0);

    // The owner enters a manual weight: the owner cannot approve it themselves.
    UUID o = open(plant, "PB 10 OW " + (1000 + (int) (Math.random() * 8999)));
    toGross(o);
    tx(() -> gate.weigh(o, new WeighmentRequest(new BigDecimal("28"), false, true, "Indicator off", "WB-1"), null, OWNER));
    refused("an approver cannot approve their own manual weight", GateRuleViolation.class, "someone other", () -> gate.approveManualWeight(o, null, OWNER));

    // Cancellation before stock; refused after stock.
    refused("a watchman cannot cancel", GateRuleViolation.class, "Only the owner", () -> gate.cancel(o, new CancelRequest("left"), WATCH));
    TokenView c = tx(() -> gate.cancel(o, new CancelRequest("Vehicle left without unloading"), OWNER));
    ok("owner cancels a weighed load before stock -> CANCELLED", "CANCELLED".equals(c.stage()));
    UUID again2 = open(plant, tx(() -> jdbc.sql("select vehicle_no from gate_token where id = ?").param(o).query(String.class).single()));
    ok("the cancelled vehicle can open a new token", again2 != null);
    refused("a billed token cannot be cancelled", GateRuleViolation.class, "already in stock", () -> gate.cancel(m, new CancelRequest("x"), OWNER));

    ok("audit chain intact after the gate scenarios", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
