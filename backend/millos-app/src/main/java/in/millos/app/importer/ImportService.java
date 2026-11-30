package in.millos.app.importer;

import in.millos.app.audit.AuditService;
import in.millos.domain.admin.AdminRuleViolation;
import in.millos.domain.admin.PartyRules;
import in.millos.domain.admin.UserAdmin;
import in.millos.domain.labour.LabourRuleViolation;
import in.millos.domain.labour.LabourRules;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spreadsheet imports for setting a mill up: parties, customers, workers and opening stock. Every row is checked with the
 * same rules as the screens (and against the database and the rest of the file for duplicates); a preview reports each
 * row's problems, and an import writes nothing unless every row is clean, then writes all rows in one transaction.
 */
@Service
public class ImportService {
  public static final int MAX_ROWS = 2000;
  private final JdbcClient jdbc;
  private final AuditService audit;

  public ImportService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public record ImportRequest(UUID plantId, String fileName, List<Map<String, String>> rows) {}
  public record RowProblem(int row, String message) {}
  public record Result(String kind, int rows, boolean imported, List<RowProblem> problems) {}

  static String v(Map<String, String> r, String k) { String s = r.get(k); return s == null || s.isBlank() ? null : s.trim(); }
  static BigDecimal num(Map<String, String> r, String k, String label) {
    String s = v(r, k);
    if (s == null) return null;
    try { return new BigDecimal(s.replace(",", "")); } catch (NumberFormatException e) { throw new ImportRowProblem(label + " '" + s + "' is not a number"); }
  }
  static class ImportRowProblem extends RuntimeException {
    private static final long serialVersionUID = 1L;
    ImportRowProblem(String m) { super(m); }
  }

  /** A prepared row: what to write, and a key to catch the same row twice in one file. */
  record Prepared(String key, Runnable write) {}
  interface Preparer { Prepared prepare(Map<String, String> row); }

  private Result run(String kind, ImportRequest req, boolean commit, Authentication who, Preparer p) {
    List<Map<String, String>> rows = req.rows() == null ? List.of() : req.rows();
    if (rows.isEmpty()) throw new ImportRefused("The file has no rows under the header");
    if (rows.size() > MAX_ROWS) throw new ImportRefused("At most " + MAX_ROWS + " rows at a time; split the file");
    List<RowProblem> problems = new ArrayList<>();
    List<Prepared> ok = new ArrayList<>();
    Map<String, Integer> seen = new HashMap<>();
    for (int i = 0; i < rows.size(); i++) {
      int rowNo = i + 2;   // row 1 is the header in the spreadsheet
      try {
        Prepared pr = p.prepare(rows.get(i));
        Integer first = seen.putIfAbsent(pr.key(), rowNo);
        if (first != null) throw new ImportRowProblem("Same as row " + first);
        ok.add(pr);
      } catch (ImportRowProblem | AdminRuleViolation | LabourRuleViolation e) {
        problems.add(new RowProblem(rowNo, e.getMessage()));
      }
    }
    if (!commit || !problems.isEmpty()) return new Result(kind, rows.size(), false, problems);
    for (Prepared pr : ok) pr.write().run();
    jdbc.sql("insert into import_batch(tenant_id, plant_id, kind, rows, file_name, imported_by) values (current_tenant(), ?, ?, ?, ?, ?)")
        .params(req.plantId(), kind, rows.size(), req.fileName() == null || req.fileName().isBlank() ? null : req.fileName().trim(), who.getName()).update();
    audit.record(who.getName(), "import." + kind.toLowerCase(), req.fileName(), null, rows.size() + " rows", null);
    return new Result(kind, rows.size(), true, List.of());
  }

  /** Farmers, brokers, traders, suppliers, transporters, agencies: kind, name, mobile, pan, gstin, address. */
  @Transactional
  public Result parties(ImportRequest req, boolean commit, Authentication who) {
    return run("PARTIES", req, commit, who, r -> {
      String kind = v(r, "kind") == null ? null : v(r, "kind").toUpperCase();
      String name = v(r, "name") == null ? null : v(r, "name").replaceAll("\\s+", " ");
      PartyRules.require(kind, name);
      String phone = UserAdmin.requireMobile(v(r, "mobile")), pan = PartyRules.requirePan(v(r, "pan")), gstin = PartyRules.requireGstin(v(r, "gstin"));
      if (jdbc.sql("select count(*) from party where kind = ? and lower(name) = lower(?)").params(kind, name).query(Long.class).single() > 0)
        throw new ImportRowProblem("There is already a " + kind.toLowerCase() + " named " + name);
      String address = v(r, "address");
      return new Prepared(kind + "|" + name.toLowerCase(), () -> jdbc.sql("insert into party(tenant_id, kind, name, phone, pan, gstin, address) values (current_tenant(), ?, ?, ?, ?, ?, ?)")
          .params(kind, name, phone, pan, gstin, address).update());
    });
  }

  /** Customers: name, gstin, state_code (two digits; from the GSTIN when left empty), credit_limit, mobile, address. */
  @Transactional
  public Result customers(ImportRequest req, boolean commit, Authentication who) {
    return run("CUSTOMERS", req, commit, who, r -> {
      String name = v(r, "name") == null ? null : v(r, "name").replaceAll("\\s+", " ");
      if (name == null) throw new ImportRowProblem("Give the customer's name");
      String gstin = PartyRules.requireGstin(v(r, "gstin"));
      String state = v(r, "state_code") != null ? v(r, "state_code") : gstin == null ? null : gstin.substring(0, 2);
      if (state == null || !state.matches("\\d{2}")) throw new ImportRowProblem("Give the two-digit GST state code (for example 36 for Telangana)");
      if (gstin != null && !gstin.startsWith(state)) throw new ImportRowProblem("The GSTIN belongs to state " + gstin.substring(0, 2) + ", not " + state);
      BigDecimal limit = num(r, "credit_limit", "Credit limit");
      if (limit != null && limit.signum() < 0) throw new ImportRowProblem("Credit limit cannot be negative");
      String phone = UserAdmin.requireMobile(v(r, "mobile"));
      if (jdbc.sql("select count(*) from party where kind = 'CUSTOMER' and lower(name) = lower(?)").param(name).query(Long.class).single() > 0)
        throw new ImportRowProblem("There is already a customer named " + name);
      String address = v(r, "address");
      return new Prepared(name.toLowerCase(), () -> jdbc.sql("""
          insert into party(tenant_id, kind, name, gstin, state_code, credit_limit_inr, phone, address) values (current_tenant(), 'CUSTOMER', ?, ?, ?, ?, ?, ?)""")
          .params(name, gstin, state, limit, phone, address).update());
    });
  }

  /** Workers: code, name, kind (PERMANENT/CASUAL/HAMALI), daily_rate, gang (created when new), leader (yes/no), uan, esi_no, mobile. */
  @Transactional
  public Result workers(ImportRequest req, boolean commit, Authentication who) {
    if (req.plantId() == null || jdbc.sql("select count(*) from plant where id = ?").param(req.plantId()).query(Long.class).single() == 0)
      throw new ImportRefused("Choose the plant the workers belong to");
    Map<String, UUID> gangs = new HashMap<>();
    jdbc.sql("select id, name from gang where plant_id = ?").param(req.plantId()).query().listOfRows().forEach(g -> gangs.put(((String) g.get("name")).toLowerCase(), (UUID) g.get("id")));
    Set<String> leaders = new HashSet<>();
    jdbc.sql("select lower(g.name) from worker w join gang g on g.id = w.gang_id where w.is_leader and g.plant_id = ?").param(req.plantId()).query(String.class).list().forEach(leaders::add);
    return run("WORKERS", req, commit, who, r -> {
      String kind = v(r, "kind") == null ? null : v(r, "kind").toUpperCase();
      String mobile = v(r, "mobile") == null ? null : v(r, "mobile").replaceAll("\\D", "").replaceFirst("^91(?=\\d{10}$)", "");
      LabourRules.Worker w = new LabourRules.Worker(v(r, "name"), kind, num(r, "daily_rate", "Daily rate"), v(r, "uan"), v(r, "esi_no"), mobile);
      String code = v(r, "code") == null ? null : v(r, "code").toUpperCase().replaceAll("\\s+", "-");
      if (code == null || !code.matches("[A-Z0-9][A-Z0-9-]{0,15}")) throw new ImportRowProblem("Worker code: letters, digits and dashes, for example W-101");
      if (jdbc.sql("select count(*) from worker where code = ?").param(code).query(Long.class).single() > 0) throw new ImportRowProblem("Worker " + code + " already exists");
      String gang = v(r, "gang");
      if ("HAMALI".equals(kind) && gang == null) throw new ImportRowProblem("A hamali worker belongs to a gang");
      boolean leader = v(r, "leader") != null && Set.of("yes", "y", "true", "1").contains(v(r, "leader").toLowerCase());
      if (leader && gang == null) throw new ImportRowProblem("Only a gang member can lead a gang");
      if (leader && !leaders.add(gang.toLowerCase())) throw new ImportRowProblem("Gang " + gang + " already has a leader");
      UUID plant = req.plantId();
      return new Prepared(code, () -> {
        UUID gangId = null;
        if (gang != null) gangId = gangs.computeIfAbsent(gang.toLowerCase(), k -> {
          UUID id = UUID.randomUUID();
          jdbc.sql("insert into gang(id, tenant_id, plant_id, name, created_by) values (?, current_tenant(), ?, ?, ?)").params(id, plant, gang, who.getName()).update();
          return id;
        });
        jdbc.sql("insert into worker(tenant_id, plant_id, code, name, kind, daily_rate, gang_id, is_leader, uan, esi_no, mobile, created_by) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(plant, code, w.name(), kind, w.dailyRate(), gangId, leader, w.uan(), w.esiNo(), w.mobile(), who.getName()).update();
      });
    });
  }

  /** Opening stock: location (an existing one), item, qty_mt, bags, rate_per_qtl. Once per location and item; within capacity. */
  @Transactional
  public Result openingStock(ImportRequest req, boolean commit, Authentication who) {
    if (req.plantId() == null || jdbc.sql("select count(*) from plant where id = ?").param(req.plantId()).query(Long.class).single() == 0)
      throw new ImportRefused("Choose the plant the stock is at");
    Map<String, BigDecimal[]> room = new LinkedHashMap<>();   // location -> {capacity (or null), free}
    jdbc.sql("""
        select l.code, l.capacity_mt, coalesce((select sum(qty_mt) from stock_ledger s where s.plant_id = l.plant_id and s.location = l.code), 0) as held
        from stock_location l where l.plant_id = ? and l.active""").param(req.plantId()).query().listOfRows()
        .forEach(l -> room.put(((String) l.get("code")).toLowerCase(), new BigDecimal[] {(BigDecimal) l.get("capacity_mt"),
            l.get("capacity_mt") == null ? null : ((BigDecimal) l.get("capacity_mt")).subtract((BigDecimal) l.get("held"))}));
    Map<String, String> codes = new HashMap<>();
    jdbc.sql("select code from stock_location where plant_id = ? and active").param(req.plantId()).query(String.class).list().forEach(c -> codes.put(c.toLowerCase(), c));
    return run("OPENING_STOCK", req, commit, who, r -> {
      String loc = v(r, "location"), item = v(r, "item") == null ? null : v(r, "item").toUpperCase().replaceAll("\\s+", "-");
      if (loc == null || !codes.containsKey(loc.toLowerCase())) throw new ImportRowProblem("Location '" + (loc == null ? "" : loc) + "' is not a location of this plant; add it under Inventory first");
      String location = codes.get(loc.toLowerCase());
      if (item == null) throw new ImportRowProblem("Give the item, for example PADDY-1121 or RICE-HEAD-1121");
      BigDecimal qty = num(r, "qty_mt", "Quantity");
      if (qty == null || qty.signum() <= 0) throw new ImportRowProblem("Quantity (MT) must be more than zero");
      BigDecimal bags = num(r, "bags", "Bags"), rate = num(r, "rate_per_qtl", "Rate");
      if (bags != null && (bags.signum() <= 0 || bags.stripTrailingZeros().scale() > 0)) throw new ImportRowProblem("Bags must be a whole number above zero");
      if (rate != null && rate.signum() < 0) throw new ImportRowProblem("Rate cannot be negative");
      if (jdbc.sql("select count(*) from stock_ledger where plant_id = ? and location = ? and item = ? and movement = 'OPENING'").params(req.plantId(), location, item).query(Long.class).single() > 0)
        throw new ImportRowProblem(item + " at " + location + " already has an opening balance");
      BigDecimal[] cap = room.get(location.toLowerCase());
      if (cap[1] != null) {
        cap[1] = cap[1].subtract(qty);
        if (cap[1].signum() < 0) throw new ImportRowProblem(location + " holds at most " + cap[0].stripTrailingZeros().toPlainString() + " MT; this row takes it over");
      }
      UUID plant = req.plantId();
      Integer b = bags == null ? null : bags.intValue();
      return new Prepared(location.toLowerCase() + "|" + item, () -> jdbc.sql("""
          insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, rate_per_qtl, reference) values (current_tenant(), ?, ?, ?, 'OPENING', ?, ?, ?, 'Opening balance (import)')""")
          .params(plant, location, item, qty, b, rate).update());
    });
  }

  /** The whole file is refused (empty, too long, no plant); shown as-is. */
  public static class ImportRefused extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public ImportRefused(String m) { super(m); }
  }
}
