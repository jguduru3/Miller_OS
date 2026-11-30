package in.millos.app.cmr;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.cmr.CmrService.*;
import in.millos.domain.gate.GateRuleViolation;
import in.millos.app.gate.GateScenario;
import in.millos.app.reports.ReportsService;
import in.millos.app.stock.InventoryService;
import in.millos.domain.cmr.CmrRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** CMR through the real CmrService and GateService: agreement, trucks, deliveries with FRK, depot results, closing. */
public final class CmrScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER"), STORE = new Auth("baldev", "STORE_MANAGER"), WATCH = new Auth("ramesh", "GATE_WATCHMAN");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  public static void run(UUID plant) {
    System.out.println("\n## CMR (real CmrService, GateService)");
    JdbcClient jdbc = new JdbcClient();
    CmrService c = new CmrService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    java.util.function.Function<UUID, Map<String, Object>> pos = id -> tx(() -> c.agreements()).stream().filter(a -> id.equals(a.get("id"))).findFirst().orElseThrow();
    java.util.function.Function<String, BigDecimal> stock = loc -> tx(() -> jdbc.sql("select coalesce(sum(qty_mt), 0) from stock_ledger where location = ?").param(loc).query(BigDecimal.class).single());

    refused("a rice type other than RAW or BOILED is refused", CmrRuleViolation.class, "RAW or BOILED",
        () -> c.createAgreement(new AgreementRequest("Kharif H", "TSCSC", "PARBOILED", d("20"), d("67"), d("100"), null, today.plusDays(30), null), OWNER));
    UUID ag = (UUID) tx(() -> c.createAgreement(new AgreementRequest("Kharif H", "TSCSC", "raw", d("20"), d("67"), d("100"), null, today.plusDays(30), null), OWNER)).get("id");
    refused("a second open agreement for the same season, agency and rice is refused", CmrRuleViolation.class, "already an open",
        () -> c.createAgreement(new AgreementRequest("Kharif H", "TSCSC", "RAW", d("5"), d("67"), null, null, today.plusDays(30), null), OWNER));

    refused("a CMR truck must name its agreement", GateRuleViolation.class, "Choose the CMR agreement",
        () -> GateScenario.openToken(plant, "TS 05 UB 7001", "CMR", null));
    refused("a purchase truck cannot carry a CMR agreement", GateRuleViolation.class, "Only a CMR truck",
        () -> GateScenario.openToken(plant, "TS 05 UB 7002", "DIRECT", ag));
    UUID tok = GateScenario.openToken(plant, "TS 05 UB 7003", "CMR", ag);
    owner("insert into weighment(tenant_id, token_id, kind, kg, stable, manual, device_id) values ('" + tenant + "','" + tok + "','GROSS',33400,true,false,'WB-1'),('" + tenant + "','" + tok + "','TARE',11000,true,false,'WB-1')");
    ok("paddy received comes from the weighbridge: 22.4 MT; rice owed at 67% = 15.008 MT", d("22.4").compareTo((BigDecimal) pos.apply(ag).get("receivedMt")) == 0
        && d("15.008").compareTo((BigDecimal) pos.apply(ag).get("riceDueMt")) == 0);
    refused("once the 20 MT allotment is received, no more CMR trucks for it", in.millos.domain.cmr.CmrRuleViolation.class, "fully received",
        () -> GateScenario.openToken(plant, "TS 05 UB 7004", "CMR", ag));

    UUID lot = UUID.randomUUID();
    owner("insert into production_lot(id, tenant_id, plant_id, lot_no, kind, variety, status, custody) values ('" + lot + "','" + tenant + "','" + plant + "','MILL-U1-0777','MILLING','1121','CLOSED',true)");
    owner("insert into qc_test(tenant_id, lot_id, report_no, results, verdict, tested_by) values ('" + tenant + "','" + lot + "','QC-U1-07770','{\"brokenPct\":22}','PASS','lab')");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "','" + plant + "','Godown CMR-H','CUSTODY-RICE-HEAD-1121','RECEIPT',20,'lot 777'),"
        + "('" + tenant + "','" + plant + "','FRK Store H','FRK','RECEIPT',0.5,'kernels bought')");
    DeliveryRequest base = new DeliveryRequest(ag, plant, "ACK-H-1", "Depot 2 · Miryalguda", "ts05ub8812", 200, d("10"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("100"), "FRK Store H", null, null);
    refused("CMR rice comes from custody stock, not the mill's own", CmrRuleViolation.class, "custody rice stock",
        () -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-1", "Depot 2", "TS 05 UB 8812", 200, d("10"), "Godown A", "RICE-HEAD-1121", lot, d("100"), "FRK Store H", null, null), STORE));
    refused("80 kg FRK for 10 MT rice is outside the 1:100 blend", CmrRuleViolation.class, "should be 100 kg",
        () -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-1", "Depot 2", "TS 05 UB 8812", 200, d("10"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("80"), "FRK Store H", null, null), STORE));
    UUID n1 = (UUID) tx(() -> c.deliver(base, STORE)).get("id");
    ok("ACK-H-1: 10 MT rice and 100 kg FRK left stock; the note waits for the depot", stock.apply("Godown CMR-H").compareTo(d("10")) == 0 && stock.apply("FRK Store H").compareTo(d("0.4")) == 0
        && d("10").compareTo((BigDecimal) pos.apply(ag).get("pendingMt")) == 0);
    refused("the same ACK number cannot be recorded twice", CmrRuleViolation.class, "already recorded", () -> c.deliver(base, STORE));
    refused("never more than is owed: 5.009 MT when 5.008 MT is left", CmrRuleViolation.class, "Only 5.008 MT",
        () -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-9", "Depot 2", "TS 05 UB 8812", 100, d("5.009"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("50.09"), "FRK Store H", null, null), STORE));

    refused("a rejection needs the depot's reason", CmrRuleViolation.class, "reason", () -> c.recordResult(n1, new ResultRequest("REJECTED", ""), STORE));
    tx(() -> c.recordResult(n1, new ResultRequest("REJECTED", "Broken 27%, above the 25% limit"), STORE));
    ok("rejected rice came back to Godown CMR-H (20 MT); nothing pending", stock.apply("Godown CMR-H").compareTo(d("20")) == 0 && ((BigDecimal) pos.apply(ag).get("pendingMt")).signum() == 0);
    refused("the depot's result is recorded once", CmrRuleViolation.class, "already recorded", () -> c.recordResult(n1, new ResultRequest("ACCEPTED", null), STORE));
    UUID n2 = (UUID) tx(() -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-2", "Depot 2 · Miryalguda", "TS 05 UB 8812", 200, d("10"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("100"), "FRK Store H", null, n1), STORE)).get("id");
    refused("a rejected note is re-delivered once", CmrRuleViolation.class, "already been re-delivered",
        () -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-3", "Depot 2", "TS 05 UB 8812", 50, d("1"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("10"), "FRK Store H", null, n1), STORE));
    tx(() -> c.recordResult(n2, new ResultRequest("ACCEPTED", null), STORE));
    ok("re-delivery ACK-H-2 accepted: 10 MT accepted, 5.008 MT still owed", d("10").compareTo((BigDecimal) pos.apply(ag).get("acceptedMt")) == 0
        && d("5.008").compareTo((BigDecimal) pos.apply(ag).get("balanceMt")) == 0);
    ok("the delivery register links the rejected note to its re-delivery", tx(() -> c.deliveries(ag)).stream().anyMatch(k -> "ACK-H-1".equals(k.get("ackNo")) && "ACK-H-2".equals(k.get("redeliveredAs"))));

    UUID n3 = (UUID) tx(() -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-4", "Depot 1 · Nalgonda", "TS 05 UB 8813", 40, d("2"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("20"), "FRK Store H", today.minusDays(10), null), STORE)).get("id");
    ReportsService r = new ReportsService(jdbc, new InventoryService(jdbc, new AuditService(jdbc), Clock.systemUTC()), c, new in.millos.app.maintenance.MaintenanceService(jdbc, new AuditService(jdbc), Clock.systemUTC()), new in.millos.app.energy.EnergyService(jdbc, new AuditService(jdbc), Clock.systemUTC()), Clock.systemUTC());
    ok("a note without the depot's result after 10 days shows on the owner's report", tx(() -> r.alerts(plant)).stream().anyMatch(a -> a.code().equals("CMR_RESULTS_PENDING")));
    refused("closing needs every depot result first", CmrRuleViolation.class, "every note", () -> c.closeAgreement(ag, "Allotment cut by agency", OWNER));
    tx(() -> c.recordResult(n3, new ResultRequest("ACCEPTED", null), STORE));
    refused("closing with 3.008 MT still owed needs a reason", CmrRuleViolation.class, "still owed", () -> c.closeAgreement(ag, null, OWNER));
    tx(() -> c.closeAgreement(ag, "Agency recovered the 3 MT shortfall in cash", OWNER));
    ok("agreement closed with its reason", "CLOSED".equals(pos.apply(ag).get("status")));
    refused("a closed agreement takes no more deliveries", CmrRuleViolation.class, "closed",
        () -> c.deliver(new DeliveryRequest(ag, plant, "ACK-H-5", "Depot 2", "TS 05 UB 8812", 10, d("0.5"), "Godown CMR-H", "CUSTODY-RICE-HEAD-1121", lot, d("5"), "FRK Store H", null, null), STORE));
    ok("audit chain intact after CMR", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
