package in.millos.app.labour;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.labour.LabourService.*;
import in.millos.domain.labour.LabourRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Labour through the real LabourService on a plant of its own, with exact wage figures. */
public final class LabourScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER"), STORE = new Auth("baldev", "STORE_MANAGER"), ACCT = new Auth("lakshmi", "ACCOUNTANT");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Labour (real LabourService)");
    JdbcClient jdbc = new JdbcClient();
    LabourService l = new LabourService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata")), d2 = today.minusDays(2), d1 = today.minusDays(1);
    UUID plant = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'L9', 'Labour unit')");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, reference, occurred_at) values ('" + tenant + "','" + plant + "','Silo L','PADDY-1121','RECEIPT',24,400,'Token 9101','" + d2 + " 11:00+05:30')");

    UUID gang = (UUID) tx(() -> l.addGang(new GangRequest(plant, "Mallesh gang"), OWNER)).get("id");
    refused("a second gang of the same name is refused", LabourRuleViolation.class, "already a gang", () -> l.addGang(new GangRequest(plant, "Mallesh gang"), OWNER));
    java.util.function.Function<WorkerRequest, UUID> add = w -> (UUID) tx(() -> l.addWorker(w, OWNER)).get("id");
    UUID mallesh = add.apply(new WorkerRequest(plant, "L-1", "Mallesh", "hamali", null, gang, true, null, null, "+91 98480 22338"));
    UUID raju = add.apply(new WorkerRequest(plant, "L-2", "Raju", "HAMALI", null, gang, false, null, null, null));
    UUID venkat = add.apply(new WorkerRequest(plant, "L-3", "Venkat", "HAMALI", null, gang, false, null, null, null));
    UUID ramulu = add.apply(new WorkerRequest(plant, "L-4", "Ramulu", "CASUAL", d("500"), null, false, null, null, null));
    UUID sita = add.apply(new WorkerRequest(plant, "L-5", "Sita", "PERMANENT", d("600"), null, false, "100200300400", null, null));
    UUID gopal = add.apply(new WorkerRequest(plant, "L-6", "Gopal", "CASUAL", d("400"), null, false, null, null, null));
    refused("a casual worker needs a daily rate", LabourRuleViolation.class, "daily rate", () -> l.addWorker(new WorkerRequest(plant, "L-7", "X", "CASUAL", null, null, false, null, null, null), OWNER));
    refused("a hamali worker belongs to a gang", LabourRuleViolation.class, "belongs to a gang", () -> l.addWorker(new WorkerRequest(plant, "L-7", "X", "HAMALI", null, null, false, null, null, null), OWNER));
    refused("one leader per gang", LabourRuleViolation.class, "already has a leader", () -> l.addWorker(new WorkerRequest(plant, "L-7", "X", "HAMALI", null, gang, true, null, null, null), OWNER));
    refused("a UAN is 12 digits", LabourRuleViolation.class, "12 digits", () -> l.addWorker(new WorkerRequest(plant, "L-7", "X", "PERMANENT", d("600"), null, false, "1234", null, null), OWNER));

    tx(() -> l.markAttendance(new AttendanceRequest(plant, d2, List.of(new Mark(mallesh, "P"), new Mark(raju, "P"), new Mark(venkat, "H"), new Mark(ramulu, "P"), new Mark(sita, "P"))), STORE));
    tx(() -> l.markAttendance(new AttendanceRequest(plant, d1, List.of(new Mark(ramulu, "P"), new Mark(sita, "H"), new Mark(gopal, "P"))), STORE));
    refused("attendance cannot be marked for tomorrow", LabourRuleViolation.class, "future", () -> l.markAttendance(new AttendanceRequest(plant, today.plusDays(1), List.of(new Mark(ramulu, "P"))), STORE));

    tx(() -> l.recordPieceWork(new PieceRequest(gang, d2, "unload", 420, d("6"), null), STORE));
    refused("50 more bags unloaded than the gate recorded need a reason", LabourRuleViolation.class, "gate recorded 0 bags", () -> l.recordPieceWork(new PieceRequest(gang, d2, "UNLOAD", 50, d("6"), null), STORE));
    tx(() -> l.recordPieceWork(new PieceRequest(gang, d2, "STACK", 100, d("3"), null), STORE));
    refused("piece work on a day no one in the gang was present is refused", LabourRuleViolation.class, "marked present", () -> l.recordPieceWork(new PieceRequest(gang, d1, "LOAD", 100, d("5"), null), STORE));

    tx(() -> l.giveAdvance(new AdvanceRequest(ramulu, d("500"), "CASH", "Medical"), STORE));
    refused("a cash advance over ₹10,000 is refused (s.40A(3))", LabourRuleViolation.class, "40A(3)", () -> l.giveAdvance(new AdvanceRequest(ramulu, d("12000"), "CASH", "House repair"), STORE));

    owner("insert into tenant_setting(tenant_id, key, value, updated_by) values ('" + tenant + "', 'labour', '{\"minimumWagePerDay\": 450, \"pfApplies\": true, \"esiApplies\": true}', 'owner') "
        + "on conflict (tenant_id, key) do update set value = tenant_setting.value || excluded.value");
    Map<String, Object> prep = tx(() -> l.prepare(new SheetRequest(plant, today.minusDays(6), today), ACCT));
    UUID sheet = (UUID) prep.get("id");
    Map<String, Object> s = tx(() -> l.sheet(sheet));
    java.util.function.Function<String, Map<String, Object>> line = name -> ((List<Map<String, Object>>) s.get("lines")).stream().filter(x -> name.equals(x.get("name"))).findFirst().orElseThrow();
    ok("gang's ₹2,820 (420 x ₹6 + 100 x ₹3) shared by attendance: Mallesh ₹1,128, Raju ₹1,128, Venkat (half day) ₹564",
        d("1128.00").compareTo((BigDecimal) line.apply("Mallesh").get("pieceWages")) == 0 && d("1128.00").compareTo((BigDecimal) line.apply("Raju").get("pieceWages")) == 0
            && d("564.00").compareTo((BigDecimal) line.apply("Venkat").get("pieceWages")) == 0);
    ok("Ramulu: 2 days x ₹500 = ₹1,000; PF ₹120, ESI ₹8, advance ₹500 recovered; net ₹372",
        d("1000.00").compareTo((BigDecimal) line.apply("Ramulu").get("gross")) == 0 && d("120").compareTo((BigDecimal) line.apply("Ramulu").get("pfEmployee")) == 0
            && d("8").compareTo((BigDecimal) line.apply("Ramulu").get("esiEmployee")) == 0 && d("500.00").compareTo((BigDecimal) line.apply("Ramulu").get("advanceRecovered")) == 0
            && d("372.00").compareTo((BigDecimal) line.apply("Ramulu").get("net")) == 0);
    ok("Sita: 1.5 days x ₹600 = ₹900; net ₹785 after PF ₹108 and ESI ₹7", d("785.00").compareTo((BigDecimal) line.apply("Sita").get("net")) == 0);
    ok("Gopal at ₹400 a day is flagged below the ₹450 minimum", Boolean.TRUE.equals(line.apply("Gopal").get("belowMinimum")) && ((Number) prep.get("belowMinimum")).intValue() == 1);

    refused("the accountant who prepared the sheet cannot approve it", LabourRuleViolation.class, "someone other", () -> l.approve(sheet, null, ACCT));
    refused("approving pay below the minimum wage needs the approver's reason", LabourRuleViolation.class, "below the minimum wage", () -> l.approve(sheet, null, OWNER));
    tx(() -> l.approve(sheet, "Gopal is an apprentice on the agreed trainee rate", OWNER));
    refused("approved: attendance of the period is locked", LabourRuleViolation.class, "approved wage sheet", () -> l.markAttendance(new AttendanceRequest(plant, d2, List.of(new Mark(venkat, "P"))), STORE));
    refused("approved: the period cannot be prepared again", LabourRuleViolation.class, "approved wage sheet", () -> l.prepare(new SheetRequest(plant, today.minusDays(3), today), ACCT));

    tx(() -> l.pay(sheet, new PayRequest(ramulu, "CASH", null), ACCT));
    refused("a bank payment needs its reference", LabourRuleViolation.class, "UTR", () -> l.pay(sheet, new PayRequest(sita, "BANK", null), ACCT));
    tx(() -> l.pay(sheet, new PayRequest(sita, "BANK", "SBIN226123456789"), ACCT));
    refused("a worker is paid once", LabourRuleViolation.class, "already paid", () -> l.pay(sheet, new PayRequest(ramulu, "CASH", null), ACCT));
    ok("Ramulu's advance is fully recovered", ((List<Map<String, Object>>) tx(() -> l.roster(plant)).get("workers")).stream()
        .filter(w -> "Ramulu".equals(w.get("name"))).allMatch(w -> ((BigDecimal) w.get("advanceOutstanding")).signum() == 0));
    for (UUID w : List.of(mallesh, raju, venkat, gopal)) tx(() -> l.pay(sheet, new PayRequest(w, "CASH", null), ACCT));
    ok("all paid: the sheet is PAID", "PAID".equals(tx(() -> l.sheet(sheet)).get("status")));
    // Loading checked against the bags dispatched (V25), on a plant of its own.
    UUID p8 = UUID.randomUUID(), g8gang, w8, cust8 = UUID.randomUUID(), ord8 = UUID.randomUUID(), inv8 = UUID.randomUUID(), inv8b = UUID.randomUUID();
    LocalDate day = today.minusDays(3), dayB = today.minusDays(4);
    owner("insert into plant(id, tenant_id, code, name) values ('" + p8 + "', '" + tenant + "', 'L8', 'Loading unit')");
    g8gang = (UUID) tx(() -> l.addGang(new GangRequest(p8, "Loading gang"), OWNER)).get("id");
    UUID gang8 = g8gang;
    w8 = (UUID) tx(() -> l.addWorker(new WorkerRequest(p8, "L8-1", "Yadaiah", "HAMALI", null, gang8, true, null, null, null), OWNER)).get("id");
    UUID w8f = w8;
    tx(() -> l.markAttendance(new AttendanceRequest(p8, day, List.of(new Mark(w8f, "P"))), STORE));
    tx(() -> l.markAttendance(new AttendanceRequest(p8, dayB, List.of(new Mark(w8f, "P"))), STORE));
    owner("insert into party(id, tenant_id, kind, name, state_code) values ('" + cust8 + "','" + tenant + "','CUSTOMER','Bran buyer','36')");
    owner("insert into sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by) values ('" + ord8 + "','" + tenant + "','" + p8
        + "','SO-L8-1','" + cust8 + "','36','CONFIRMED',270000,6750,6750,0,283500,'s')");
    owner("insert into sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) values (9801,'" + tenant + "','" + ord8 + "',1,'BRAN',20,1800,5)");
    owner("insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, distance_km, eway_bill_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by) values ('" + inv8 + "','" + tenant + "','" + p8
        + "','" + ord8 + "','L8/26-27/00001','" + day + "','TS 05 UB 1234',100,'391012345679','MANUAL',270000,6750,6750,0,283500,'s')");
    owner("insert into dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt, bags) values (9801,'" + tenant + "','" + inv8 + "',9801,'G1','BRAN',15,300)");
    tx(() -> l.recordPieceWork(new PieceRequest(gang8, day, "LOAD", 300, d("5"), null), STORE));
    refused("loading beyond the 300 bags dispatched that day needs a reason", LabourRuleViolation.class, "Dispatches recorded 0 bags loaded", () -> l.recordPieceWork(new PieceRequest(gang8, day, "LOAD", 50, d("5"), null), STORE));
    tx(() -> l.recordPieceWork(new PieceRequest(gang8, day, "LOAD", 50, d("5"), "Reloaded a lorry after its tarpaulin tore"), STORE));
    ok("300 bags loaded against 300 dispatched accepted; 50 more only with a reason", tx(() -> l.pieceWork(p8, day, day)).size() == 2);
    // A day whose dispatch has no bag count (an older client): loading cannot be checked, so it is not refused.
    owner("insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by) values ('" + inv8b + "','" + tenant + "','" + p8
        + "','" + ord8 + "','L8/26-27/00002','" + dayB + "','TS 05 UB 1234','MANUAL',18000,450,450,0,18900,'s')");
    owner("insert into dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt) values (9802,'" + tenant + "','" + inv8b + "',9801,'G1','BRAN',1)");
    tx(() -> l.recordPieceWork(new PieceRequest(gang8, dayB, "LOAD", 40, d("5"), null), STORE));
    ok("a day with a dispatch without bags is not checked (no false alarm)", tx(() -> l.pieceWork(p8, dayB, dayB)).size() == 1);
    boolean refusedBadBags;
    try { owner("insert into dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt, bags) values (9803,'" + tenant + "','" + inv8b + "',9801,'G1','BRAN',1,2)"); refusedBadBags = false; }
    catch (RuntimeException e) { refusedBadBags = String.valueOf(e.getMessage()).contains("dispatch_line_bags"); }
    ok("the database refuses 2 bags for 1 MT (500 kg a bag)", refusedBadBags);

    ok("audit chain intact after labour", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
