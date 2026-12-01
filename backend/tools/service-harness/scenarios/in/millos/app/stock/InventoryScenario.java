package in.millos.app.stock;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.stock.InventoryService.*;
import in.millos.domain.stock.StockRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Godowns through the real InventoryService: capacity, transfers, counts with maker-checker, ageing, minimum levels. */
public final class InventoryScenario {
  static final Auth STORE = new Auth("baldev", "STORE_MANAGER"), OWNER = new Auth("shalender", "OWNER"), MGR = new Auth("manager", "MILL_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  public static void run(UUID plant) {
    System.out.println("\n## Inventory (real InventoryService)");
    JdbcClient jdbc = new JdbcClient();
    InventoryService inv = new InventoryService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    java.util.function.BiFunction<String, String, BigDecimal> bal = (loc, item) ->
        tx(() -> jdbc.sql("select coalesce(sum(qty_mt), 0) from stock_ledger where location = ? and item = ?").params(loc, item).query(BigDecimal.class).single());
    // 200 days ago 60 MT, 100 days ago 40 MT, 10 days ago 30 MT, and 50 MT used 5 days ago: FIFO leaves 10 (100 d) + 30 (10 d)... plus 40? see below.
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, occurred_at) values "
        + "('" + tenant + "','" + plant + "','Silo 9','PADDY-PR11','RECEIPT',60,'old', now() - interval '200 days'),"
        + "('" + tenant + "','" + plant + "','Silo 9','PADDY-PR11','RECEIPT',40,'mid', now() - interval '100 days'),"
        + "('" + tenant + "','" + plant + "','Silo 9','PADDY-PR11','RECEIPT',30,'new', now() - interval '10 days'),"
        + "('" + tenant + "','" + plant + "','Silo 9','PADDY-PR11','CONSUMPTION',-80,'milled', now() - interval '5 days')");

    refused("capacity below what the location already holds is refused", StockRuleViolation.class, "already holds",
        () -> inv.saveLocation(new LocationRequest(plant, "Silo 9", "SILO", d("40"), true), STORE));
    tx(() -> inv.saveLocation(new LocationRequest(plant, "Silo 9", "silo", d("60"), true), STORE));
    tx(() -> inv.saveLocation(new LocationRequest(plant, "Godown K", "GODOWN", d("25"), true), STORE));
    ok("locations show stock held and capacity", tx(() -> inv.locations(plant)).stream().anyMatch(l -> "Silo 9".equals(l.get("code")) && d("50").compareTo((BigDecimal) l.get("qtyMt")) == 0));

    Map<String, Object> ageing = tx(() -> inv.ageing(plant)).stream().filter(r -> "Silo 9".equals(r.get("location"))).findFirst().orElseThrow();
    ok("FIFO ageing: 80 MT out used the 200-day and 20 of the 100-day stock; 20 MT 91-180 days, 30 MT under 30 days, oldest 100 days",
        d("20").compareTo((BigDecimal) ageing.get("d91to180")) == 0 && d("30").compareTo((BigDecimal) ageing.get("upTo30")) == 0
            && ((BigDecimal) ageing.get("over180")).signum() == 0 && Long.valueOf(100).equals(ageing.get("oldestDays")));

    refused("transfer to the same place refused", StockRuleViolation.class, "different location", () -> inv.transfer(new TransferRequest(plant, "Silo 9", "silo 9", "PADDY-PR11", d("1"), null), STORE));
    refused("transfer beyond the destination's capacity refused by the database", DataIntegrityViolationException.class, "over capacity",
        () -> inv.transfer(new TransferRequest(plant, "Silo 9", "Godown K", "PADDY-PR11", d("26"), null), STORE));
    refused("transfer of more than the source holds refused by the database", DataIntegrityViolationException.class, "not enough stock",
        () -> inv.transfer(new TransferRequest(plant, "Silo 9", "Godown X", "PADDY-PR11", d("50.001"), null), STORE));
    Map<String, Object> tr = tx(() -> inv.transfer(new TransferRequest(plant, "Silo 9", "Godown K", "PADDY-PR11", d("20"), 400), STORE));
    ok("transfer " + tr.get("transferRef") + " moved 20 MT; both sides balance", bal.apply("Silo 9", "PADDY-PR11").compareTo(d("30")) == 0 && bal.apply("Godown K", "PADDY-PR11").compareTo(d("20")) == 0);

    CountResult small = tx(() -> inv.count(new CountRequest(plant, "Godown K", "PADDY-PR11", d("19.950"), d("2300")), STORE));
    ok("count within 0.5% posts at once (-0.05 MT)", "POSTED".equals(small.status()) && bal.apply("Godown K", "PADDY-PR11").compareTo(d("19.950")) == 0);
    CountResult big = tx(() -> inv.count(new CountRequest(plant, "Silo 9", "PADDY-PR11", d("28"), d("2300")), STORE));
    ok("count 6.67% short waits for approval; book untouched", "PENDING".equals(big.status()) && big.needsOwnerApproval() && bal.apply("Silo 9", "PADDY-PR11").compareTo(d("30")) == 0);
    refused("the store manager cannot decide", StockRuleViolation.class, "Only the owner or mill manager", () -> inv.decide(big.id(), new DecisionRequest(true, null), STORE));
    refused("rejecting needs a reason", StockRuleViolation.class, "reason", () -> inv.decide(big.id(), new DecisionRequest(false, " "), OWNER));
    // Stock moves between count and approval: the approved correction brings today's book to the counted 28 MT.
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "','" + plant + "','Silo 9','PADDY-PR11','RECEIPT',5,'late truck')");
    Map<String, Object> dec = tx(() -> inv.decide(big.id(), new DecisionRequest(true, "Recounted with the yard supervisor"), OWNER));
    ok("approved: posted " + dec.get("postedMt") + " MT so the book equals the count", "POSTED".equals(dec.get("status")) && bal.apply("Silo 9", "PADDY-PR11").compareTo(d("28")) == 0);
    refused("a decided count is final", StockRuleViolation.class, "already been decided", () -> inv.decide(big.id(), new DecisionRequest(false, "changed mind"), MGR));

    CountResult own = tx(() -> inv.count(new CountRequest(plant, "Godown K", "PADDY-PR11", d("15"), d("2300")), OWNER));
    refused("the owner cannot approve the owner's own count", StockRuleViolation.class, "who counted", () -> inv.decide(own.id(), new DecisionRequest(true, null), OWNER));
    tx(() -> inv.decide(own.id(), new DecisionRequest(false, "Bags in stack C were not counted"), MGR));
    ok("rejected count leaves the book alone", bal.apply("Godown K", "PADDY-PR11").compareTo(d("19.950")) == 0);

    tx(() -> inv.setMinimum(new ReorderRequest(plant, "PADDY-PR11", d("100")), STORE));
    ok("minimum stock alert: PADDY-PR11 below 100 MT", tx(() -> inv.minimums(plant)).stream().anyMatch(m -> "PADDY-PR11".equals(m.get("item")) && Boolean.TRUE.equals(m.get("below"))));
    List<Map<String, Object>> mv = tx(() -> inv.movements(plant, "Silo 9", null));
    ok("movement history for a location (" + mv.size() + " entries)", mv.size() >= 6);
    ok("count register shows pending, posted and rejected", tx(() -> inv.counts(plant, null)).size() == 3);
    ok("audit chain intact after inventory", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
