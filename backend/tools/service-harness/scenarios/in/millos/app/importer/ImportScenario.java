package in.millos.app.importer;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.importer.ImportService.ImportRequest;
import in.millos.app.importer.ImportService.Result;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Spreadsheet imports through the real ImportService on a plant of their own. */
public final class ImportScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER");

  static Map<String, String> row(String... kv) { Map<String, String> m = new java.util.LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]); return m; }

  public static void run() {
    System.out.println("\n## Spreadsheet import (real ImportService)");
    JdbcClient jdbc = new JdbcClient();
    ImportService s = new ImportService(jdbc, new AuditService(jdbc));
    UUID plant = UUID.randomUUID();
    String tag = String.valueOf(System.nanoTime() % 100000);
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'I9', 'Import unit')");
    owner("insert into stock_location(tenant_id, plant_id, code, kind, capacity_mt) values ('" + tenant + "','" + plant + "','GODOWN-I9','GODOWN',100)");
    java.util.function.Supplier<Long> parties = () -> tx(() -> jdbc.sql("select count(*) from party").query(Long.class).single());

    // Parties: problems by spreadsheet row (the header is row 1); nothing written while any row has a problem.
    tx(() -> jdbc.sql("insert into party(tenant_id, kind, name) values (current_tenant(), 'FARMER', ?)").param("Existing Farmer " + tag).update());
    List<Map<String, String>> mixed = List.of(
        row("kind", "farmer", "name", "Ramaiah " + tag, "mobile", "+91 98480 22338"),
        row("kind", "FARMER", "name", "Bad Phone " + tag, "mobile", "12345"),
        row("kind", "MILLER", "name", "Unknown Kind " + tag),
        row("kind", "FARMER", "name", "ramaiah " + tag),
        row("kind", "FARMER", "name", "Existing Farmer " + tag));
    long before = parties.get();
    Result pv = tx(() -> s.parties(new ImportRequest(null, "parties.xlsx", mixed), true, OWNER));
    ok("an import with problems writes nothing: rows " + pv.problems().stream().map(p -> String.valueOf(p.row())).toList() + " named", !pv.imported() && parties.get() == before
        && pv.problems().stream().map(p -> p.row()).toList().equals(List.of(3, 4, 5, 6)));
    ok("each problem says what is wrong (mobile, kind, same as row 2, already exists)", pv.problems().get(0).message().contains("10-digit")
        && pv.problems().get(1).message().contains("must be one of") && pv.problems().get(2).message().equals("Same as row 2") && pv.problems().get(3).message().contains("already a farmer"));
    Result ok1 = tx(() -> s.parties(new ImportRequest(null, "parties.xlsx", List.of(mixed.get(0), row("kind", "BROKER", "name", "Venkat Broker " + tag, "pan", "ABCPV1234K"))), true, OWNER));
    ok("a clean file imports every row; the mobile is normalised", ok1.imported() && parties.get() == before + 2
        && "9848022338".equals(tx(() -> jdbc.sql("select phone from party where name = ?").param("Ramaiah " + tag).query(String.class).single())));
    ok("the import is recorded (batch with file name, and the audit trail)", tx(() -> jdbc.sql("select count(*) from import_batch where kind = 'PARTIES' and file_name = 'parties.xlsx' and rows = 2").query(Long.class).single()) >= 1
        && tx(() -> jdbc.sql("select count(*) from audit_log where action = 'import.parties'").query(Long.class).single()) >= 1);

    // Customers: state from the GSTIN, or checked against it.
    Result cu = tx(() -> s.customers(new ImportRequest(null, "customers.csv", List.of(
        row("name", "Deccan Rice " + tag, "gstin", "36AAECD4321K1Z9", "credit_limit", "5,00,000"),
        row("name", "Wrong State " + tag, "gstin", "36AAECD4321K1Z9", "state_code", "29"),
        row("name", "Minus " + tag, "state_code", "36", "credit_limit", "-1"))), false, OWNER));
    ok("customers: GSTIN of another state and a negative limit refused; preview writes nothing", cu.problems().size() == 2 && !cu.imported()
        && cu.problems().get(0).message().contains("belongs to state 36"));
    tx(() -> s.customers(new ImportRequest(null, "customers.csv", List.of(row("name", "Deccan Rice " + tag, "gstin", "36AAECD4321K1Z9", "credit_limit", "5,00,000"))), true, OWNER));
    ok("customer imported with state 36 from the GSTIN and limit ₹5,00,000", tx(() -> jdbc.sql("select state_code || '|' || credit_limit_inr::bigint from party where name = ?").param("Deccan Rice " + tag).query(String.class).single()).equals("36|500000"));

    // Workers: a gang made once for several rows; one leader per gang.
    Result w = tx(() -> s.workers(new ImportRequest(plant, "workers.xlsx", List.of(
        row("code", "I9-1", "name", "Mallaiah", "kind", "HAMALI", "gang", "North gang", "leader", "yes"),
        row("code", "I9-2", "name", "Bheemaiah", "kind", "HAMALI", "gang", "North gang"),
        row("code", "I9-3", "name", "Second leader", "kind", "HAMALI", "gang", "north gang", "leader", "Y"),
        row("code", "I9-4", "name", "No gang", "kind", "HAMALI"),
        row("code", "I9-5", "name", "Casual", "kind", "CASUAL", "daily_rate", "500"))), false, OWNER));
    ok("workers: a second leader for the gang and a hamali without a gang refused", w.problems().size() == 2 && w.problems().get(0).row() == 4 && w.problems().get(1).row() == 5);
    tx(() -> s.workers(new ImportRequest(plant, "workers.xlsx", List.of(
        row("code", "I9-1", "name", "Mallaiah", "kind", "HAMALI", "gang", "North gang", "leader", "yes"),
        row("code", "I9-2", "name", "Bheemaiah", "kind", "HAMALI", "gang", "North gang"),
        row("code", "I9-5", "name", "Casual", "kind", "CASUAL", "daily_rate", "500"))), true, OWNER));
    ok("one gang made for both hamali rows, with its leader", tx(() -> jdbc.sql("select count(*) from gang where plant_id = ?").param(plant).query(Long.class).single()) == 1
        && tx(() -> jdbc.sql("select count(*) from worker w join gang g on g.id = w.gang_id where g.plant_id = ? and w.is_leader").param(plant).query(Long.class).single()) == 1);

    // Opening stock: existing locations only; capacity across the rows; once per location and item.
    Result st = tx(() -> s.openingStock(new ImportRequest(plant, "stock.xlsx", List.of(
        row("location", "godown-i9", "item", "paddy 1121", "qty_mt", "60", "bags", "1500"),
        row("location", "GODOWN-I9", "item", "BRAN", "qty_mt", "50"),
        row("location", "Nowhere", "item", "HUSK", "qty_mt", "5"))), false, OWNER));
    ok("opening stock: 60 + 50 MT over a 100 MT godown refused at the row that overflows; an unknown location refused",
        st.problems().size() == 2 && st.problems().get(0).row() == 3 && st.problems().get(0).message().contains("holds at most 100") && st.problems().get(1).message().contains("not a location"));
    tx(() -> s.openingStock(new ImportRequest(plant, "stock.xlsx", List.of(row("location", "godown-i9", "item", "paddy 1121", "qty_mt", "60", "bags", "1500"))), true, OWNER));
    ok("opening balance posted (60 MT, 1,500 bags, item and location normalised)", tx(() -> jdbc.sql("select qty_mt::int || '|' || bags from stock_ledger where plant_id = ? and location = 'GODOWN-I9' and item = 'PADDY-1121' and movement = 'OPENING'").param(plant).query(String.class).single()).equals("60|1500"));
    Result again = tx(() -> s.openingStock(new ImportRequest(plant, "stock.xlsx", List.of(row("location", "GODOWN-I9", "item", "PADDY-1121", "qty_mt", "1"))), false, OWNER));
    ok("a second opening balance for the same item and place is refused", again.problems().size() == 1 && again.problems().get(0).message().contains("already has an opening balance"));

    List<Map<String, String>> big = new ArrayList<>();
    for (int i = 0; i < 2001; i++) big.add(row("kind", "FARMER", "name", "F" + i));
    refused("more than 2,000 rows is refused as a whole", ImportService.ImportRefused.class, "At most 2000", () -> s.parties(new ImportRequest(null, "big.csv", big), false, OWNER));
    ok("audit chain intact after imports", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
