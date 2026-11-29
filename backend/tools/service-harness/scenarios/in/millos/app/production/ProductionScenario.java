package in.millos.app.production;

import static in.millos.app.Harness.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.audit.AuditService;
import in.millos.app.production.ProductionService.*;
import in.millos.domain.production.ProductionRuleViolation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Milling, sortex and packing through the real ProductionService, fed by the paddy the gate scenario received. */
public final class ProductionScenario {
  static final Auth OP = new Auth("pragun", "PRODUCTION_MANAGER"), FLOOR = new Auth("floor", "MILL_MANAGER");
  static final Auth QC = new Auth("lab", "QC_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  static BigDecimal stock(JdbcClient jdbc, String loc, String item) {
    return tx(() -> jdbc.sql("select coalesce(sum(qty_mt), 0) from stock_ledger where location = ? and item = ?").params(loc, item).query(BigDecimal.class).single());
  }

  public static void run(UUID plant) {
    System.out.println("\n## Production (real ProductionService)");
    JdbcClient jdbc = new JdbcClient();
    ProductionService p = new ProductionService(jdbc, new AuditService(jdbc), new ObjectMapper());
    // 100 MT own paddy and 30 MT government (CMR) paddy in stock.
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "', '" + plant
        + "', 'Silo 2', 'PADDY-1121', 'RECEIPT', 100, 'seed'), ('" + tenant + "', '" + plant + "', 'Silo 3', 'CUSTODY-PADDY-1121', 'RECEIPT', 30, 'seed')");

    LotView lot = tx(() -> p.open(new OpenLotRequest(plant, "MILLING", "1121", d("100"), "Line 1"), OP));
    ok("lot numbered per plant and step (" + lot.lotNo() + ")", lot.lotNo().matches("MILL-U1-\\d{4}"));
    LotView lot2 = tx(() -> p.open(new OpenLotRequest(plant, "milling", "1121", null, null), OP));
    ok("next lot number follows", Integer.parseInt(lot2.lotNo().substring(8)) == Integer.parseInt(lot.lotNo().substring(8)) + 1);
    refused("unknown production step refused", ProductionRuleViolation.class, "must be one of", () -> p.open(new OpenLotRequest(plant, "DRYING", null, null, null), OP));
    UUID id = lot.id();

    refused("issuing more than the silo holds refused by the database", DataIntegrityViolationException.class, "not enough stock",
        () -> p.issue(id, new IssueRequest("Silo 2", "PADDY-1121", d("100001"), null), OP));
    tx(() -> p.issue(id, new IssueRequest("Silo 2", "PADDY-1121", d("100000"), null), OP));
    ok("silo emptied by the issue", stock(jdbc, "Silo 2", "PADDY-1121").signum() == 0);
    refused("government paddy cannot join an own-paddy lot", ProductionRuleViolation.class, "separate lot",
        () -> p.issue(id, new IssueRequest("Silo 3", "CUSTODY-PADDY-1121", d("1000"), null), OP));

    refused("output before stating where it is stored refused", ProductionRuleViolation.class, "Choose where",
        () -> p.output(id, new OutputRequest("HEAD_RICE", d("1000"), null), OP));
    for (Object[] o : List.of(new Object[]{"HEAD_RICE", "52000", "Godown A"}, new Object[]{"BROKEN", "13000", "Godown B"}, new Object[]{"REJECTION", "1500", "Godown B"},
        new Object[]{"BRAN", "9500", "Yard"}, new Object[]{"HUSK", "21000", "Yard"}, new Object[]{"MOISTURE_LOSS", "2000", null}))
      tx(() -> p.output(id, new OutputRequest((String) o[0], d((String) o[1]), (String) o[2]), OP));
    ok("head rice posted to stock as RICE-HEAD-1121 (52 MT)", stock(jdbc, "Godown A", "RICE-HEAD-1121").compareTo(d("52")) == 0);
    ok("moisture loss is not stock", tx(() -> jdbc.sql("select count(*) from stock_ledger where item like '%MOISTURE%'").query(Long.class).single()) == 0L);
    refused("outputs beyond the input refused", ProductionRuleViolation.class, "more than the", () -> p.output(id, new OutputRequest("BRAN", d("1001"), "Yard"), OP));

    // Correction: a wrong bran entry, reversed by an approver; stock follows.
    LotView afterWrong = tx(() -> p.output(id, new OutputRequest("BRAN", d("500"), "Yard"), OP));
    long wrong = tx(() -> jdbc.sql("select max(id) from lot_movement where lot_id = ? and fraction = 'BRAN'").param(id).query(Long.class).single());
    refused("reversal needs an approver role", ProductionRuleViolation.class, "Only the owner", () -> p.reverse(id, new ReverseRequest(wrong, "typo"), QC));
    tx(() -> p.reverse(id, new ReverseRequest(wrong, "Double entry"), OP));
    ok("reversal took bran back to 9,500 kg and stock back to 9.5 MT",
        afterWrong.outputsKg().get("BRAN").compareTo(d("10000")) == 0 && stock(jdbc, "Yard", "BRAN").compareTo(d("9.5")) == 0);
    refused("the same entry cannot be reversed twice", RuntimeException.class, null, () -> p.reverse(id, new ReverseRequest(wrong, "again"), OP));

    LotView closed = tx(() -> p.close(id, null, OP));
    ok("balanced lot closes: head rice 52.00%, outturn 66.50%", "CLOSED".equals(closed.status())
        && closed.balance().headRiceYieldPct().compareTo(d("52.00")) == 0 && closed.balance().totalRiceOutturnPct().compareTo(d("66.50")) == 0);
    refused("a closed lot is frozen", ProductionRuleViolation.class, "closed", () -> p.output(id, new OutputRequest("BRAN", d("1"), "Yard"), OP));
    refused("reopening needs a reason", ProductionRuleViolation.class, "needs a reason", () -> p.reopen(id, new ReasonRequest(" "), OP));
    tx(() -> p.reopen(id, new ReasonRequest("Husk weighment corrected"), OP));
    tx(() -> p.close(id, null, OP));

    // Custody lot with an unexplained loss: needs an approver's reason.
    LotView cmr = tx(() -> p.open(new OpenLotRequest(plant, "MILLING", "1121", null, null), OP));
    tx(() -> p.issue(cmr.id(), new IssueRequest("Silo 3", "CUSTODY-PADDY-1121", d("30000"), null), OP));
    tx(() -> p.output(cmr.id(), new OutputRequest("HEAD_RICE", d("15000"), "Godown C"), OP));
    ok("custody output stays custody stock", stock(jdbc, "Godown C", "CUSTODY-RICE-HEAD-1121").compareTo(d("15")) == 0);
    refused("a lot outside tolerance cannot close without a reason", ProductionRuleViolation.class, "unaccounted", () -> p.close(cmr.id(), null, FLOOR));
    LotView ex = tx(() -> p.close(cmr.id(), new ReasonRequest("Husk and bran not weighed; scale under repair"), FLOOR));
    ok("approver closes it with the reason; exception recorded", ex.balance().exception()
        && Boolean.TRUE.equals(tx(() -> jdbc.sql("select (close_result ->> 'exception')::boolean from production_lot where id = ?").param(cmr.id()).query(Boolean.class).single())));

    // Sortex fed from the milling lot: genealogy links the two, and a cycle is refused.
    LotView sortex = tx(() -> p.open(new OpenLotRequest(plant, "SORTEX", "1121", null, null), OP));
    tx(() -> p.issue(sortex.id(), new IssueRequest("Godown A", "RICE-HEAD-1121", d("20000"), id), OP));
    Map<String, Object> det = tx(() -> p.detail(sortex.id()));
    ok("sortex lot traces back to " + lot.lotNo(), ((Set<?>) det.get("upstream")).contains(lot.lotNo()));
    ok("detail carries the journal and live balance", ((List<?>) det.get("movements")).size() == 1 && det.get("balance") != null);
    ok("milling lot lists sortex downstream", ((Set<?>) tx(() -> p.detail(id)).get("downstream")).contains(sortex.lotNo()));
    LotView reopenMill = tx(() -> p.reopen(id, new ReasonRequest("trace test"), OP));
    refused("a genealogy cycle is refused", ProductionRuleViolation.class, "cycle",
        () -> p.issue(id, new IssueRequest("Godown A", "RICE-HEAD-1121", d("1"), sortex.id()), OP));
    ok("lot list for the plant", tx(() -> p.list(plant, "OPEN")).size() >= 2 && reopenMill.status().equals("OPEN"));
    ok("audit chain intact after production", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
