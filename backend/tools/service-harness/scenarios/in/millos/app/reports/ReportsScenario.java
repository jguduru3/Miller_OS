package in.millos.app.reports;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.stock.InventoryService;
import in.millos.domain.reports.Alert;
import in.millos.domain.reports.DailySummary;
import in.millos.domain.reports.ReportRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Margins, alerts and the daily summary through the real ReportsService, on a plant of its own with known figures. */
public final class ReportsScenario {
  static BigDecimal d(String s) { return new BigDecimal(s); }
  static UUID plant, customer;
  static int seq = 0;

  @SuppressWarnings("unchecked")
  public static void run(UUID mainPlant) {
    System.out.println("\n## Reports (real ReportsService)");
    JdbcClient jdbc = new JdbcClient();
    ReportsService r = new ReportsService(jdbc, new InventoryService(jdbc, new AuditService(jdbc), Clock.systemUTC()), new in.millos.app.cmr.CmrService(jdbc, new AuditService(jdbc), Clock.systemUTC()), new in.millos.app.maintenance.MaintenanceService(jdbc, new AuditService(jdbc), Clock.systemUTC()), new in.millos.app.energy.EnergyService(jdbc, new AuditService(jdbc), Clock.systemUTC()), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    plant = UUID.randomUUID(); customer = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'R9', 'Reports unit')");
    owner("insert into party(id, tenant_id, kind, name, state_code, credit_limit_inr) values ('" + customer + "', '" + tenant + "', 'CUSTOMER', 'Reports Buyer', '03', 100000)");

    // Paddy bought today: 400 qtl of PR126 at ₹2,450/qtl landed.
    UUID token = UUID.randomUUID();
    owner("insert into gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, variety, stage) values ('" + token + "','" + tenant + "','" + plant + "', 9901, 'PB 10 AB 9901', 'Kamala Devi', 'DIRECT', 'PR126', 'BILLING')");
    owner("insert into purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, net_payable, landed_cost_per_qtl, plant_id) values ('" + tenant + "','" + token + "','PB-R9-9901', 400, 2400, 960000, 960000, 2450, '" + plant + "')");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "','" + plant + "','Silo R','PADDY-PR126','RECEIPT',40,'gate 9901')");

    // A milling lot today: 40,000 kg in; 20,600 head rice, 5,300 broken, 3,800 bran, 8,500 husk, 1,800 moisture.
    UUID lot = UUID.randomUUID();
    owner("insert into production_lot(id, tenant_id, plant_id, lot_no, kind, variety, status) values ('" + lot + "','" + tenant + "','" + plant + "','MILL-R9-0001','MILLING','PR126','OPEN')");
    owner("insert into lot_movement(tenant_id, lot_id, kind, fraction, kg, location, item, actor) values ('" + tenant + "','" + lot + "','INPUT',null,40000,'Silo R','PADDY-PR126','prod')");
    for (String[] o : new String[][]{{"HEAD_RICE", "20600"}, {"BROKEN", "5300"}, {"BRAN", "3800"}, {"HUSK", "8500"}, {"MOISTURE_LOSS", "1800"}})
      owner("insert into lot_movement(tenant_id, lot_id, kind, fraction, kg, actor) values ('" + tenant + "','" + lot + "','OUTPUT','" + o[0] + "'," + o[1] + ",'prod')");
    owner("update production_lot set status = 'CLOSED', closed_at = now() where id = '" + lot + "'");
    owner("insert into qc_test(tenant_id, lot_id, report_no, results, verdict, tested_by) values ('" + tenant + "','" + lot + "','QC-R9-00001','{\"brokenPct\":4}','PASS','lab')");

    // Recent selling prices (₹/qtl): head rice 4,200; bran 1,800; husk 400. Broken not yet sold.
    sale("RICE-HEAD-PR126", "2", "4200", lot, today, false);
    sale("BRAN", "1", "1800", null, today, false);
    sale("HUSK", "1", "400", null, today, false);
    Map<String, Object> m = tx(() -> r.lotMargins(plant, today, today)).get(0);
    ok("without a recent price for broken rice the margin is incomplete and says why", Boolean.FALSE.equals(m.get("complete")) && ((List<String>) m.get("missingPrices")).equals(List.of("RICE-BROKEN")) && m.get("margin") == null);
    sale("RICE-BROKEN", "1", "2600", lot, today, false);
    Map<String, Object> m2 = tx(() -> r.lotMargins(plant, today, today)).get(0);
    ok("MILL-R9-0001: paddy ₹9,80,000, outputs ₹11,05,400, margin ₹1,25,400 (12.80%, ₹313.50 per qtl paddy)",
        d("980000.00").compareTo((BigDecimal) m2.get("paddyCost")) == 0 && d("1105400.00").compareTo((BigDecimal) m2.get("outputValue")) == 0
            && d("125400.00").compareTo((BigDecimal) m2.get("margin")) == 0 && d("12.80").compareTo((BigDecimal) m2.get("marginPct")) == 0
            && d("313.50").compareTo((BigDecimal) m2.get("marginPerQtlPaddy")) == 0);
    ok("the paddy cost is the variety's recent landed cost (₹2,450/qtl)", d("2450.00").compareTo((BigDecimal) m2.get("paddyCostPerQtl")) == 0);
    refused("a period backwards is refused", ReportRuleViolation.class, "from date on or before", () -> r.lotMargins(plant, today, today.minusDays(1)));

    // Alerts: an invoice 95 days old, a payment waiting 30 hours, a weighbridge never seen, an item below minimum.
    sale("BRAN", "3", "1800", null, today.minusDays(95), true);
    owner("insert into payment(tenant_id, plant_id, payment_no, payee_name, payee_kind, amount, mode, reference, status, requested_by, requested_at) values ('"
        + tenant + "','" + plant + "','PY-R9-00001','Kamala Devi','FARMER',150000,'RTGS','SBIN226123456789','PENDING','acct', now() - interval '30 hours')");
    tx(() -> jdbc.sql("select device_register(?, 'WB-R9')").param(plant).query(String.class).single());
    owner("insert into stock_reorder(tenant_id, plant_id, item, min_mt, updated_by) values ('" + tenant + "','" + plant + "','RICE-HEAD-PR126', 100, 'owner')");
    List<Alert> alerts = tx(() -> r.alerts(plant));
    List<String> codes = alerts.stream().map(Alert::code).toList();
    ok("alerts: " + codes, codes.containsAll(List.of("PAYMENTS_PENDING", "RECEIVABLE_OVER_90", "WEIGHBRIDGE_SILENT", "BELOW_MINIMUM")));
    ok("most urgent first: the ₹1.5 L payment waiting over a day, then the ₹56,700 invoice 95 days old",
        codes.get(0).equals("PAYMENTS_PENDING") && alerts.get(0).severity() == Alert.Severity.HIGH && codes.get(1).equals("RECEIVABLE_OVER_90")
            && d("56700.00").compareTo(alerts.get(1).amount()) == 0);

    DailySummary s = tx(() -> r.daily(plant, today));
    ok("daily: 1 truck, 40 MT paddy (₹9,60,000), 40 MT milled, 25.9 MT rice, head rice 51.50%",
        s.trucksIn() == 1 && d("40").compareTo(s.paddyReceivedMt()) == 0 && d("960000").compareTo(s.purchaseValue()) == 0
            && d("40").compareTo(s.paddyMilledMt()) == 0 && d("25.9").compareTo(s.riceProducedMt()) == 0 && d("51.50").compareTo(s.headRiceYieldPct()) == 0);
    ok("daily: today's four invoices total ₹1,38,600 (taxable ₹1,32,000 + 5%)", d("138600.00").compareTo(s.invoiced()) == 0);
    ok("daily message is ready to share: " + s.text().lines().findFirst().orElse(""), s.text().contains("Paddy in: 40.0 MT from 1 truck (₹9,60,000)") && s.text().contains("urgent"));
  }

  /** An invoice raised directly (as a dispatch already made), dated as given; overdue ones are left unpaid. */
  static void sale(String item, String qtyMt, String rate, UUID lot, LocalDate date, boolean old) {
    int n = ++seq;
    UUID order = UUID.randomUUID(), dispatch = UUID.randomUUID();
    BigDecimal taxable = new BigDecimal(qtyMt).multiply(BigDecimal.TEN).multiply(new BigDecimal(rate));
    BigDecimal gst = taxable.multiply(new BigDecimal("0.025")), total = taxable.add(gst).add(gst);
    owner("insert into sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by) values ('"
        + order + "','" + tenant + "','" + plant + "','SO-R9-" + String.format("%05d", n) + "','" + customer + "','03','CONFIRMED'," + taxable + "," + gst + "," + gst + ",0," + total + ",'sales')");
    owner("insert into sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) values (" + (990000 + n) + ",'" + tenant + "','" + order + "',1,'" + item + "'," + qtyMt + "," + rate + ",5)");
    owner("insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, eway_bill_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by) values ('"
        + dispatch + "','" + tenant + "','" + plant + "','" + order + "','R9/" + n + "','" + date + "','PB 10 AB 1234','331009876500','MANUAL'," + taxable + "," + gst + "," + gst + ",0," + total + ",'store')");
    owner("insert into dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, lot_id, qty_mt) values ('" + tenant + "','" + dispatch + "'," + (990000 + n) + ",'Godown R','" + item + "',"
        + (lot == null ? "null" : "'" + lot + "'") + "," + qtyMt + ")");
  }
}
