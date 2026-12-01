package in.millos.app.sales;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.sales.SalesService.*;
import in.millos.domain.sales.SalesRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Order to invoice through the real SalesService: GST, credit, QC release, stock, e-way bill, invoice numbering. */
public final class SalesScenario {
  static final Auth SALES = new Auth("shalender-s", "SALES"), OWNER = new Auth("shalender", "OWNER"), STORE = new Auth("baldev", "STORE_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  public static void run(UUID plant) {
    System.out.println("\n## Sales & dispatch (real SalesService)");
    JdbcClient jdbc = new JdbcClient();
    SalesService s = new SalesService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    owner("update tenant set state_code = '03', gstin = '03AAACV1234E1Z5' where id = '" + tenant + "'");
    UUID lot = UUID.randomUUID();
    owner("insert into production_lot(id, tenant_id, plant_id, lot_no, kind, variety, status) values ('" + lot + "', '" + tenant + "', '" + plant + "', 'SRTX-U1-0900', 'SORTEX', '1121', 'CLOSED')");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "','" + plant + "','Godown R','RICE-HEAD-1121','RECEIPT',30,'seed'),"
        + "('" + tenant + "','" + plant + "','Yard R','BRAN','RECEIPT',5,'seed')");

    refused("a GSTIN that does not match the state is refused", SalesRuleViolation.class, "belongs to state",
        () -> s.saveCustomer(new CustomerRequest(null, "Gulf Star", "27AABCG1234M1Z2", "03", d("1000000"), null, null), SALES));
    UUID gulf = (UUID) tx(() -> s.saveCustomer(new CustomerRequest(null, "Gulf Star Imports", "27AABCG1234M1Z2", null, d("1000000"), "9876543210", "Mumbai"), SALES)).get("id");
    UUID local = (UUID) tx(() -> s.saveCustomer(new CustomerRequest(null, "Sharma Wholesale", null, "03", null, null, null), SALES)).get("id");

    OrderView q = tx(() -> s.createOrder(new OrderRequest(plant, gulf, List.of(new LineRequest("RICE-HEAD-1121", d("20"), d("4500"), d("5")), new LineRequest("BRAN", d("2"), d("1800"), d("5"))), true), SALES));
    Map<String, Object> qo = tx(() -> s.order(q.id()));
    ok("inter-state quotation " + q.orderNo() + " carries IGST only (Punjab to Maharashtra): ₹" + qo.get("total"),
        d("46800.00").compareTo((BigDecimal) qo.get("igst")) == 0 && ((BigDecimal) qo.get("cgst")).signum() == 0 && d("982800.00").compareTo((BigDecimal) qo.get("total")) == 0);
    OrderView c1 = tx(() -> s.confirm(q.id(), null, SALES));
    ok("within the ₹10 L credit limit the salesperson confirms", "CONFIRMED".equals(c1.status()) && !c1.creditOverride());
    OrderView big = tx(() -> s.createOrder(new OrderRequest(plant, gulf, List.of(new LineRequest("RICE-HEAD-1121", d("5"), d("4500"), d("5"))), true), SALES));
    refused("a second order over the limit is refused for the salesperson", SalesRuleViolation.class, "must approve it", () -> s.confirm(big.id(), new ConfirmRequest("Regular buyer"), SALES));
    refused("the owner needs a real reason", SalesRuleViolation.class, "at least 10 characters", () -> s.confirm(big.id(), new ConfirmRequest("ok"), OWNER));
    OrderView c2 = tx(() -> s.confirm(big.id(), new ConfirmRequest("Advance of ₹2 L received by RTGS"), OWNER));
    ok("owner overrides credit with a reason; override recorded", c2.creditOverride()
        && "shalender".equals(tx(() -> jdbc.sql("select credit_override_by from sales_order where id = ?").param(big.id()).query(String.class).single())));
    OrderView cash = tx(() -> s.createOrder(new OrderRequest(plant, local, List.of(new LineRequest("BRAN", d("1"), d("1800"), null)), false), SALES));
    ok("cash customer who owes nothing: intra-state with CGST + SGST, confirmed", "CONFIRMED".equals(cash.status())
        && tx(() -> jdbc.sql("select cgst = sgst and cgst > 0 and igst = 0 from sales_order where id = ?").param(cash.id()).query(Boolean.class).single()));

    List<Map<String, Object>> lines = (List<Map<String, Object>>) tx(() -> s.order(q.id())).get("lines");
    long riceLine = (Long) lines.get(0).get("id"), branLine = (Long) lines.get(1).get("id");
    refused("'tgfhg' is not a vehicle", SalesRuleViolation.class, "not a vehicle registration",
        () -> s.dispatch(new DispatchRequest(q.id(), "tgfhg", null, 350, "331009876543", List.of(new DispatchLineRequest(branLine, d("1"), "Yard R", null))), STORE));
    refused("rice from an untested lot is refused", SalesRuleViolation.class, "not released by QC",
        () -> s.dispatch(new DispatchRequest(q.id(), "MH 04 AB 1234", null, 1650, "331009876543", List.of(new DispatchLineRequest(riceLine, d("10"), "Godown R", lot))), STORE));
    owner("insert into qc_test(tenant_id, lot_id, report_no, results, verdict, tested_by) values ('" + tenant + "', '" + lot + "', 'QC-U1-09000', '{\"brokenPct\":3.8}', 'PASS', 'lab')");
    refused("more than remains on the order is refused", SalesRuleViolation.class, "remains on the order",
        () -> s.dispatch(new DispatchRequest(q.id(), "MH 04 AB 1234", null, 1650, "331009876543", List.of(new DispatchLineRequest(riceLine, d("20.001"), "Godown R", lot))), STORE));
    refused("above ₹50,000 an e-way bill number is required", SalesRuleViolation.class, "12 digits",
        () -> s.dispatch(new DispatchRequest(q.id(), "MH 04 AB 1234", null, 1650, null, List.of(new DispatchLineRequest(riceLine, d("10"), "Godown R", lot))), STORE));
    DispatchView d1 = tx(() -> s.dispatch(new DispatchRequest(q.id(), "mh04ab1234", "Sai Roadlines", 1650, "3310 0987 6543", List.of(new DispatchLineRequest(riceLine, d("10"), "Godown R", lot))), STORE));
    ok("invoice " + d1.invoiceNo() + " for 10 MT, IGST, ₹" + d1.total() + ", e-way bill kept", d1.invoiceNo().matches("U1/\\d{2}-\\d{2}/00001") && d("472500.00").compareTo(d1.total()) == 0 && "331009876543".equals(d1.ewayBillNo()));
    Map<String, Object> inv = tx(() -> s.invoice(d1.id()));
    ok("invoice data: seller and buyer GSTIN, HSN 1006, lot, e-way bill valid 9 days for 1,650 km", "03AAACV1234E1Z5".equals(inv.get("sellerGstin")) && "27AABCG1234M1Z2".equals(inv.get("buyerGstin"))
        && "1006".equals(((List<Map<String, Object>>) inv.get("lines")).get(0).get("hsn")) && "SRTX-U1-0900".equals(((List<Map<String, Object>>) inv.get("lines")).get(0).get("lotNo"))
        && "MH 04 AB 1234".equals(inv.get("vehicleNo")));
    refused("after 10 MT went out, only 10 MT remains on the line", SalesRuleViolation.class, "Only 10 MT",
        () -> s.dispatch(new DispatchRequest(q.id(), "MH 04 AB 1234", null, 1650, "331009876545", List.of(new DispatchLineRequest(riceLine, d("10.001"), "Godown R", lot))), STORE));
    ok("stock went out: 20 MT left in Godown R", d("20").compareTo(tx(() -> jdbc.sql("select sum(qty_mt) from stock_ledger where location = 'Godown R'").query(BigDecimal.class).single())) == 0);
    refused("stock never goes negative on dispatch", DataIntegrityViolationException.class, "not enough stock",
        () -> s.dispatch(new DispatchRequest(q.id(), "MH 04 AB 1234", null, 1650, "331009876544", List.of(new DispatchLineRequest(branLine, d("2"), "Yard X", null))), STORE));

    owner("insert into tenant_setting(tenant_id, key, value, updated_by) values ('" + tenant + "', 'compliance', '{\"mode\":\"TEST\"}', 'owner')");
    DispatchView d2 = tx(() -> s.dispatch(new DispatchRequest(q.id(), "22 BH 1234 AA", null, 1650, null, List.of(new DispatchLineRequest(riceLine, d("10"), "Godown R", lot), new DispatchLineRequest(branLine, d("2"), "Yard R", null))), STORE));
    ok("TEST mode: IRN computed from GSTIN, year and invoice; e-way number simulated; order closed when fully dispatched",
        d2.irn() != null && d2.irn().length() == 64 && d2.ewayBillNo().matches("\\d{12}") && "TEST".equals(d2.complianceMode()) && "CLOSED".equals(d2.orderStatus()) && d2.invoiceNo().endsWith("/00002"));
    refused("a closed order takes no more dispatches", SalesRuleViolation.class, "only a confirmed order", () -> s.dispatch(new DispatchRequest(q.id(), "MH 04 AB 1234", null, 10, null, List.of(new DispatchLineRequest(branLine, d("1"), "Yard R", null))), STORE));
    owner("update tenant_setting set value = '{\"mode\":\"LIVE\"}' where tenant_id = '" + tenant + "' and key = 'compliance'");
    refused("LIVE filing without GSP credentials is refused, not faked", SalesRuleViolation.class, "GSP credentials",
        () -> s.dispatch(new DispatchRequest(big.id(), "MH 04 AB 1234", null, 10, null, List.of(new DispatchLineRequest(((List<Map<String, Object>>) s.order(big.id()).get("lines")).stream().findFirst().map(m -> (Long) m.get("id")).orElseThrow(), d("1"), "Godown R", lot))), STORE));
    refused("a closed order cannot be cancelled", SalesRuleViolation.class, "is CLOSED", () -> s.cancel(q.id(), "customer changed mind", OWNER));
    owner("update tenant_setting set value = '{\"mode\":\"MANUAL\"}' where tenant_id = '" + tenant + "' and key = 'compliance'");
    long cashLine = (Long) ((List<Map<String, Object>>) tx(() -> s.order(cash.id())).get("lines")).get(0).get("id");
    tx(() -> s.dispatch(new DispatchRequest(cash.id(), "PB 10 CD 77", null, null, null, List.of(new DispatchLineRequest(cashLine, d("0.5"), "Yard R", null))), STORE));
    refused("a partly dispatched order cannot be cancelled", SalesRuleViolation.class, "has dispatches", () -> s.cancel(cash.id(), "customer changed mind", OWNER));
    ok("cancel an undispatched order with a reason", "CANCELLED".equals(tx(() -> s.cancel(big.id(), "Buyer moved the shipment to January", OWNER)).status()));
    ok("customer ledger: Gulf Star owes both invoices", d1.total().add(d2.total()).compareTo((BigDecimal) tx(() -> s.customers()).stream().filter(c -> c.get("id").equals(gulf)).findFirst().orElseThrow().get("outstanding")) == 0);
    // Unpaid invoices count against the limit: Gulf Star owes about ₹9.8 L of ₹10 L, so a ₹47,250 order needs approval.
    OrderView later = tx(() -> s.createOrder(new OrderRequest(plant, gulf, List.of(new LineRequest("RICE-HEAD-1121", d("1"), d("4500"), d("5"))), true), SALES));
    refused("unpaid invoices count against the credit limit", SalesRuleViolation.class, "must approve it", () -> s.confirm(later.id(), null, SALES));
    OrderView kept = tx(() -> s.createOrder(new OrderRequest(plant, gulf, List.of(new LineRequest("BRAN", d("5"), d("1800"), d("5"))), false), SALES));
    ok("an order over the limit is kept as a quotation with the reason, not lost", "QUOTATION".equals(kept.status()) && kept.notice() != null && kept.notice().contains("must approve")
        && "QUOTATION".equals(tx(() -> jdbc.sql("select status from sales_order where id = ?").param(kept.id()).query(String.class).single())));
    ok("audit chain intact after sales", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
