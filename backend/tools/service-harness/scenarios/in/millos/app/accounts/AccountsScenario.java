package in.millos.app.accounts;

import static in.millos.app.Harness.*;

import in.millos.app.accounts.AccountsService.*;
import in.millos.app.audit.AuditService;
import in.millos.app.sales.SalesService;
import in.millos.domain.accounts.AccountsRuleViolation;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Receipts, payments and Tally through the real AccountsService, on invoices raised by the real SalesService. */
public final class AccountsScenario {
  static final Auth ACCT = new Auth("lakshmi", "ACCOUNTANT"), ACCT2 = new Auth("ravi", "ACCOUNTANT"), OWNER = new Auth("shalender", "OWNER"), SALES = new Auth("shalender-s", "SALES"), STORE = new Auth("baldev", "STORE_MANAGER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run(UUID plant) {
    System.out.println("\n## Accounts (real AccountsService)");
    JdbcClient jdbc = new JdbcClient();
    AuditService audit = new AuditService(jdbc);
    AccountsService a = new AccountsService(jdbc, audit, Clock.systemUTC());
    SalesService s = new SalesService(jdbc, audit, Clock.systemUTC());
    owner("update tenant set state_code = '03', gstin = '03AAACV1234E1Z5' where id = '" + tenant + "'");
    owner("delete from tenant_setting where tenant_id = '" + tenant + "' and key = 'compliance'");
    owner("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values ('" + tenant + "','" + plant + "','Yard A','HUSK','RECEIPT',100,'seed')");
    UUID cust = (UUID) tx(() -> s.saveCustomer(new SalesService.CustomerRequest(null, "Balaji Boilers", null, "03", d("2000000"), null, null), SALES)).get("id");
    // Two invoices: 20 MT and 10 MT of husk at ₹400/qtl, 5% GST within the state = ₹84,000 and ₹42,000.
    SalesService.OrderView o = tx(() -> s.createOrder(new SalesService.OrderRequest(plant, cust, List.of(new SalesService.LineRequest("HUSK", d("30"), d("400"), d("5"))), false), SALES));
    long line = (Long) ((List<Map<String, Object>>) tx(() -> s.order(o.id())).get("lines")).get(0).get("id");
    SalesService.DispatchView i1 = tx(() -> s.dispatch(new SalesService.DispatchRequest(o.id(), "PB 10 AB 1111", null, 40, "331009876501", List.of(new SalesService.DispatchLineRequest(line, d("20"), "Yard A", null))), STORE));
    SalesService.DispatchView i2 = tx(() -> s.dispatch(new SalesService.DispatchRequest(o.id(), "PB 10 AB 1112", null, null, null, List.of(new SalesService.DispatchLineRequest(line, d("10"), "Yard A", null))), STORE));
    ok("two invoices raised: " + i1.invoiceNo() + " ₹" + i1.total() + ", " + i2.invoiceNo() + " ₹" + i2.total(), d("84000.00").compareTo(i1.total()) == 0 && d("42000.00").compareTo(i2.total()) == 0);

    refused("NEFT without the bank's UTR is refused", AccountsRuleViolation.class, "UTR", () -> a.recordReceipt(new ReceiptRequest(plant, cust, d("1000"), "NEFT", null, null), ACCT));
    refused("a receipt dated tomorrow is refused", AccountsRuleViolation.class, "future", () -> a.recordReceipt(new ReceiptRequest(plant, cust, d("1000"), "CASH", null, LocalDate.now().plusDays(2)), ACCT));
    ReceiptView r1 = tx(() -> a.recordReceipt(new ReceiptRequest(plant, cust, d("100000"), "RTGS", "HDFCR52026112912345", null), ACCT));
    ok(r1.receiptNo() + " ₹1,00,000 settles the older invoice in full and ₹16,000 of the next", r1.settled().size() == 2 && d("84000.00").compareTo((BigDecimal) r1.settled().get(0).get("amount")) == 0
        && d("16000.00").compareTo((BigDecimal) r1.settled().get(1).get("amount")) == 0 && r1.onAccount().signum() == 0);
    tx(() -> a.recordReceipt(new ReceiptRequest(plant, cust, d("150000"), "CASH", null, null), ACCT));
    refused("a second cash receipt taking the day to ₹2 lakh is refused (Sec 269ST)", AccountsRuleViolation.class, "269ST",
        () -> a.recordReceipt(new ReceiptRequest(plant, cust, d("50000"), "CASH", null, null), ACCT));
    Map<String, Object> custRow = tx(() -> s.customers()).stream().filter(c -> cust.equals(c.get("id"))).findFirst().orElseThrow();
    ok("customer paid ₹2.5 L against ₹1.26 L: ₹1.24 L on account, shown as owing −₹1,24,000", d("-124000.00").compareTo((BigDecimal) custRow.get("outstanding")) == 0);
    Map<String, Object> rec = tx(() -> a.receivables(plant));
    ok("no invoices still due for this customer", ((List<Map<String, Object>>) rec.get("invoices")).stream().noneMatch(m -> "Balaji Boilers".equals(m.get("customer"))));
    refused("the accountant cannot cancel her own receipt", AccountsRuleViolation.class, "cannot cancel it", () -> a.cancelReceipt(r1.id(), "entered against wrong customer", ACCT));
    tx(() -> a.cancelReceipt(r1.id(), "RTGS returned by the bank: wrong account", OWNER));
    Map<String, Object> rec2 = tx(() -> a.receivables(plant));
    ok("after cancelling ₹1 L, the ₹1.24 L on account settles both invoices again; nothing listed as due", ((List<Map<String, Object>>) rec2.get("invoices")).stream().noneMatch(m -> "Balaji Boilers".equals(m.get("customer"))));
    ok("and the customer is ₹24,000 in credit, matching the invoice list", d("-24000.00").compareTo((BigDecimal) tx(() -> s.customers()).stream().filter(c -> cust.equals(c.get("id"))).findFirst().orElseThrow().get("outstanding")) == 0);
    SalesService.OrderView o2 = tx(() -> s.createOrder(new SalesService.OrderRequest(plant, cust, List.of(new SalesService.LineRequest("HUSK", d("5"), d("400"), d("5"))), false), SALES));
    long line2 = (Long) ((List<Map<String, Object>>) tx(() -> s.order(o2.id())).get("lines")).get(0).get("id");
    SalesService.DispatchView i3 = tx(() -> s.dispatch(new SalesService.DispatchRequest(o2.id(), "PB 10 AB 1113", null, null, null, List.of(new SalesService.DispatchLineRequest(line2, d("5"), "Yard A", null))), STORE));
    ok("a new ₹21,000 invoice is settled from the advance at once; ₹3,000 credit left", ((List<Map<String, Object>>) tx(() -> a.receivables(plant)).get("invoices")).stream().noneMatch(m -> i3.invoiceNo().equals(m.get("invoiceNo")))
        && d("-3000.00").compareTo((BigDecimal) tx(() -> s.customers()).stream().filter(c -> cust.equals(c.get("id"))).findFirst().orElseThrow().get("outstanding")) == 0);

    // Payables: two bills for a farmer (₹1,20,000 and ₹60,000) and one for a transporter-trader.
    owner("insert into party(tenant_id, kind, name) values ('" + tenant + "','FARMER','Gurmeet Kaur')");
    UUID b1 = bill(plant, 9101, "Gurmeet Kaur", "120000", 3), b2 = bill(plant, 9102, "Gurmeet Kaur", "60000", 1), b3 = bill(plant, 9103, "Raju Grain Traders", "40000", 1);
    refused("one payment pays one seller", AccountsRuleViolation.class, "different sellers", () -> a.requestPayment(new PaymentRequest(plant, List.of(b1, b3), d("1000"), "NEFT", "SBIN226123456789"), ACCT));
    refused("not more than is due on the bills", AccountsRuleViolation.class, "Only ₹1,80,000 is due", () -> a.requestPayment(new PaymentRequest(plant, List.of(b1, b2), d("180000.01"), "NEFT", "SBIN226123456789"), ACCT));
    PaymentView cashFarmer = tx(() -> a.requestPayment(new PaymentRequest(plant, List.of(b2), d("60000"), "CASH", null), ACCT));
    ok("₹60,000 cash to a farmer for his paddy is allowed (Rule 6DD) and, under ₹1 L, paid at once", "PAID".equals(cashFarmer.status())
        && "PAID".equals(tx(() -> jdbc.sql("select status from purchase_bill where id = ?").param(b2).query(String.class).single())));
    refused("₹10,001 cash to a trader is refused (Sec 40A(3)) with how to fix it", AccountsRuleViolation.class, "record him as a farmer",
        () -> a.requestPayment(new PaymentRequest(plant, List.of(b3), d("10001"), "CASH", null), ACCT));
    PaymentView big = tx(() -> a.requestPayment(new PaymentRequest(plant, List.of(b1), d("120000"), "RTGS", "SBIN226123456789"), ACCT));
    ok("₹1,20,000 is above the ₹1 L threshold: waits for approval; bill not yet paid", "PENDING".equals(big.status())
        && "DUE".equals(tx(() -> jdbc.sql("select status from purchase_bill where id = ?").param(b1).query(String.class).single())));
    refused("while it waits, the same bill cannot be paid again", AccountsRuleViolation.class, "Only ₹0 is due", () -> a.requestPayment(new PaymentRequest(plant, List.of(b1), d("1"), "UPI", "412345678901"), ACCT2));
    refused("another accountant cannot approve", AccountsRuleViolation.class, "Only the owner or mill manager", () -> a.decidePayment(big.id(), new Decision(true, null), ACCT2));
    tx(() -> a.decidePayment(big.id(), new Decision(true, null), OWNER));
    ok("owner approves: payment PAID, bill PAID", "PAID".equals(tx(() -> jdbc.sql("select status from purchase_bill where id = ?").param(b1).query(String.class).single())));
    refused("a decided payment stays decided", AccountsRuleViolation.class, "already been decided", () -> a.decidePayment(big.id(), new Decision(false, "duplicate"), OWNER));
    ok("payables show only the trader's ₹40,000", ((List<Map<String, Object>>) tx(() -> a.payables(plant)).get("bills")).stream().filter(m -> List.of("Gurmeet Kaur", "Raju Grain Traders").contains(m.get("payee")))
        .map(m -> (BigDecimal) m.get("due")).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(d("40000.00")) == 0);

    List<Map<String, Object>> book = tx(() -> a.dayBook(plant, LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))));
    ok("day book lists today's invoices, receipts (cancelled left out), purchases and payments (" + book.size() + " entries)",
        book.stream().anyMatch(m -> "Sales".equals(m.get("type"))) && book.stream().anyMatch(m -> "Payment".equals(m.get("type")))
            && book.stream().noneMatch(m -> r1.receiptNo().equals(m.get("no"))));
    String xml = tx(() -> a.tallyExport(plant, LocalDate.now().minusDays(5), LocalDate.now().plusDays(1)));
    try {
      var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
      NodeList vouchers = doc.getElementsByTagName("VOUCHER");
      boolean allBalance = true; int sales = 0, receipts = 0, payments = 0, purchases = 0;
      for (int i = 0; i < vouchers.getLength(); i++) {
        Element v = (Element) vouchers.item(i);
        BigDecimal sum = BigDecimal.ZERO;
        NodeList amts = v.getElementsByTagName("AMOUNT");
        for (int j = 0; j < amts.getLength(); j++) sum = sum.add(new BigDecimal(amts.item(j).getTextContent()));
        allBalance &= sum.signum() == 0;
        switch (v.getAttribute("VCHTYPE")) { case "Sales" -> sales++; case "Receipt" -> receipts++; case "Payment" -> payments++; case "Purchase" -> purchases++; default -> { } }
      }
      final int fs = sales, fr = receipts, fp = payments, fpu = purchases;
      ok("Tally file is valid XML; " + vouchers.getLength() + " vouchers each balance to zero (" + fs + " sales, " + fpu + " purchases, " + fr + " receipts, " + fp + " payments)",
          allBalance && fs >= 2 && fr >= 1 && fp >= 2 && fpu >= 3 && !xml.contains("RC-U1-00001<"));
    } catch (Exception e) { ok("Tally file parses: " + e.getMessage(), false); }
    ok("audit chain intact after accounts", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }

  static UUID bill(UUID plant, int token, String party, String amount, int daysAgo) {
    UUID t = UUID.randomUUID(), b = UUID.randomUUID();
    owner("insert into gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage) values ('" + t + "','" + tenant + "','" + plant + "'," + token + ",'PB 10 AB " + token + "','" + party + "','DIRECT','BILLING')");
    owner("insert into purchase_bill(id, tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, net_payable, plant_id, created_at) values ('" + b + "','" + tenant + "','" + t + "','PB-U1-" + token + "',50,2400," + amount + "," + amount + ",'" + plant + "', now() - interval '" + daysAgo + " days')");
    return b;
  }
}
