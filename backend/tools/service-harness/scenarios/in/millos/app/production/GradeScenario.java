package in.millos.app.production;

import static in.millos.app.Harness.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.accounts.BankStatementService;
import in.millos.app.audit.AuditService;
import in.millos.app.items.ItemService;
import in.millos.app.items.ItemService.PresetRequest;
import in.millos.app.production.ProductionService.*;
import in.millos.app.reports.ReportsService;
import in.millos.domain.production.ProductionRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Grades recorded at lot output, grade-wise yield, and the bank stock statement with drawing power. */
public final class GradeScenario {
  static final Auth OP = new Auth("pragun", "PRODUCTION_MANAGER"), OWNER = new Auth("shalender", "OWNER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Grades in production, grade-wise yield, bank stock statement");
    JdbcClient jdbc = new JdbcClient();
    AuditService audit = new AuditService(jdbc);
    String v = "G" + (System.nanoTime() % 10000);
    UUID plant = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'G9', 'Grades unit')");
    owner("insert into stock_location(tenant_id, plant_id, code, kind, capacity_mt) values ('" + tenant + "','" + plant + "','Silo G9','SILO',500), ('" + tenant + "','" + plant + "','Godown G9','GODOWN',500)");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, rate_per_qtl, reference) values ('" + tenant + "','" + plant + "','Silo G9','PADDY-" + v + "','OPENING',10,3900,'t')");
    tx(() -> new ItemService(jdbc, audit).applyPreset(new PresetRequest(v, "RAW", true), OWNER));

    ProductionService p = new ProductionService(jdbc, audit, new ObjectMapper());
    UUID lot = tx(() -> p.open(new OpenLotRequest(plant, "MILLING", v, d("10"), "Line 1"), OP)).id();
    tx(() -> p.issue(lot, new IssueRequest("Silo G9", "PADDY-" + v, d("10000"), null), OP));
    refused("Dubar cannot be recorded as head rice", ProductionRuleViolation.class, "cannot record head rice",
        () -> p.output(lot, new OutputRequest("HEAD_RICE", d("100"), "Godown G9", "RICE-" + v + "-DUBAR"), OP));
    refused("an item not in the catalogue is refused", ProductionRuleViolation.class, "not in the item catalogue",
        () -> p.output(lot, new OutputRequest("BROKEN", d("100"), "Godown G9", "RICE-" + v + "-NAKKU"), OP));
    tx(() -> p.output(lot, new OutputRequest("HEAD_RICE", d("5800"), "Godown G9", "rice-" + v + "-full"), OP));
    tx(() -> p.output(lot, new OutputRequest("BROKEN", d("900"), "Godown G9", "RICE-" + v + "-DUBAR"), OP));
    tx(() -> p.output(lot, new OutputRequest("BROKEN", d("400"), "Godown G9", "RICE-" + v + "-MONGRA"), OP));
    tx(() -> p.output(lot, new OutputRequest("BROKEN", d("300"), "Godown G9", "RICE-" + v + "-MONGRA"), OP));   // typed twice by mistake
    Long wrong = tx(() -> jdbc.sql("select max(id) from lot_movement where lot_id = ? and kind = 'OUTPUT'").param(lot).query(Long.class).single());
    tx(() -> p.reverse(lot, new ReverseRequest(wrong, "Mongra entered twice by the floor"), OP));
    tx(() -> p.output(lot, new OutputRequest("BRAN", d("800"), "Godown G9"), OP));
    tx(() -> p.output(lot, new OutputRequest("HUSK", d("2000"), "Godown G9"), OP));
    tx(() -> p.close(lot, null, OP));
    ok("grades go to stock as their own items (Dubar 0.9 MT in the godown)", tx(() -> jdbc.sql("select sum(qty_mt) from stock_ledger where plant_id = ? and item = ?").params(plant, "RICE-" + v + "-DUBAR").query(BigDecimal.class).single()).compareTo(d("0.9")) == 0);

    ReportsService reports = new ReportsService(jdbc, new in.millos.app.stock.InventoryService(jdbc, audit, Clock.systemUTC()), new in.millos.app.cmr.CmrService(jdbc, audit, Clock.systemUTC()),
        new in.millos.app.maintenance.MaintenanceService(jdbc, audit, Clock.systemUTC()), new in.millos.app.energy.EnergyService(jdbc, audit, Clock.systemUTC()), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    List<Map<String, Object>> gy = tx(() -> reports.gradeYield(plant, today.minusDays(1), today));
    Map<String, Object> row = gy.stream().filter(r -> v.equals(r.get("variety"))).findFirst().orElseThrow();
    List<Map<String, Object>> grades = (List<Map<String, Object>>) row.get("grades");
    java.util.function.Function<String, BigDecimal> pct = item -> grades.stream().filter(g -> item.equals(g.get("item"))).map(g -> (BigDecimal) g.get("pct")).findFirst().orElse(null);
    ok("grade-wise yield: full grain 58%, Dubar 9%, Mongra 4% (the duplicate reversed), bran 8%, husk 20%",
        d("58.00").equals(pct.apply("RICE-" + v + "-FULL")) && d("9.00").equals(pct.apply("RICE-" + v + "-DUBAR")) && d("4.00").equals(pct.apply("RICE-" + v + "-MONGRA"))
        && d("8.00").equals(pct.apply("BRAN")) && d("20.00").equals(pct.apply("HUSK")));
    ok("grades carry their catalogue names", grades.stream().anyMatch(g -> (v + " Raw Dubar").equals(g.get("name"))));

    // Bank stock statement: full grain has an opening rate; Dubar and Mongra have none (named); custody paddy apart.
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, rate_per_qtl, reference) values ('" + tenant + "','" + plant + "','Godown G9','RICE-" + v + "-FULL','OPENING',2,9000,'t'), ('"
        + tenant + "','" + plant + "','Silo G9','CUSTODY-PADDY-" + v + "','OPENING',5,null,'t')");
    owner("insert into tenant_setting(tenant_id, key, value, updated_by) values ('" + tenant + "','bank','{\"stockMarginPct\":25,\"receivablesMarginPct\":40,\"receivableMaxAgeDays\":90,\"sanctionedLimitInr\":0}','t') "
        + "on conflict (tenant_id, key) do update set value = excluded.value");
    BankStatementService bank = new BankStatementService(jdbc);
    Map<String, Object> st = tx(() -> bank.statement(plant, today));
    ok("stock valued item by item: 7.8 MT full grain at ₹9,000/qtl = ₹7,02,000", d("702000.00").compareTo((BigDecimal) st.get("stockValue")) == 0);
    ok("items without a rate are named, not guessed (Dubar, Mongra, bran, husk)", ((List<String>) st.get("unpriced")).containsAll(List.of("RICE-" + v + "-DUBAR", "RICE-" + v + "-MONGRA", "BRAN", "HUSK")));
    ok("custody (CMR) paddy is listed apart, not counted", ((List<Map<String, Object>>) st.get("custody")).stream().anyMatch(c -> ("CUSTODY-PADDY-" + v).equals(c.get("item"))));
    ok("drawing power: ₹7,02,000 less 25% margin = ₹5,26,500 (no creditors, no receivables, no limit set)", d("526500.00").compareTo((BigDecimal) st.get("drawingPower")) == 0);
    owner("update tenant_setting set value = jsonb_set(value, '{sanctionedLimitInr}', '500000') where tenant_id = '" + tenant + "' and key = 'bank'");
    ok("capped at the sanctioned limit of ₹5,00,000", d("500000").compareTo((BigDecimal) tx(() -> bank.statement(plant, today)).get("drawingPower")) == 0);
    owner("delete from tenant_setting where tenant_id = '" + tenant + "' and key = 'bank'");
  }
}
