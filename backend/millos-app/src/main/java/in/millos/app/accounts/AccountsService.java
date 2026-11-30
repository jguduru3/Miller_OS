package in.millos.app.accounts;

import in.millos.app.audit.AuditService;
import in.millos.domain.accounts.AccountsRuleViolation;
import in.millos.domain.accounts.Ageing;
import in.millos.domain.accounts.Allocation;
import in.millos.domain.accounts.Money;
import in.millos.domain.accounts.TallyVoucher;
import in.millos.domain.sales.Credit;
import in.millos.domain.sales.Gst;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Money in and out. Receipts from customers settle their oldest invoices first (the rest stays on account); payments to
 * sellers settle purchase bills and, above the mill's threshold, wait for the owner or mill manager. Income Tax cash
 * limits apply. Everything exports to Tally as balanced vouchers. Mill setting 'accounts': {"paymentApprovalInr": 100000}.
 */
@Service
public class AccountsService {
  static final BigDecimal DEFAULT_PAYMENT_APPROVAL = new BigDecimal("100000");
  static final Set<String> APPROVER_ROLES = Set.of("OWNER", "MILL_MANAGER");
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public AccountsService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record ReceiptRequest(UUID plantId, UUID customerId, BigDecimal amount, String mode, String reference, LocalDate receivedOn) {}
  public record ReceiptView(UUID id, String receiptNo, List<Map<String, Object>> settled, BigDecimal onAccount) {}
  public record PaymentRequest(UUID plantId, List<UUID> billIds, BigDecimal amount, String mode, String reference) {}
  public record PaymentView(UUID id, String paymentNo, String status, String payee, BigDecimal amount) {}
  public record Decision(boolean approve, String reason) {}

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }

  // ---------------------------------------------------------------- receipts

  @Transactional
  public ReceiptView recordReceipt(ReceiptRequest r, Authentication who) {
    String customer = jdbc.sql("select name from party where id = ? and kind = 'CUSTOMER'").param(r.customerId()).query(String.class).optional()
        .orElseThrow(() -> new AccountsNotFound("Customer " + r.customerId() + " not found"));
    String reference = Money.requireReference(r.mode(), r.reference());
    LocalDate on = r.receivedOn() == null ? today() : r.receivedOn();
    if (on.isAfter(today())) throw new AccountsRuleViolation("A receipt cannot be dated in the future");
    if (r.amount() == null || r.amount().signum() <= 0) throw new AccountsRuleViolation("Amount must be positive");
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('cash_in:' || ?::text, 0))").param(r.customerId()).query().singleRow();
    BigDecimal cashToday = jdbc.sql("""
        select coalesce(sum(amount), 0) from receipt rc where party_id = ? and mode = 'CASH' and received_on = ?
          and not exists (select 1 from receipt_cancellation c where c.receipt_id = rc.id)""").params(r.customerId(), Date.valueOf(on)).query(BigDecimal.class).single();
    Money.requireCashReceiptAllowed(r.mode(), r.amount(), cashToday);
    String no = nextNumber("RC", r.plantId(), "receipt", "receipt_no");
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into receipt(id, tenant_id, plant_id, receipt_no, party_id, amount, mode, reference, received_on, created_by) values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)")
        .params(id, r.plantId(), no, r.customerId(), r.amount(), r.mode(), reference, Date.valueOf(on), who.getName()).update();
    List<Map<String, Object>> open = jdbc.sql("""
        select dispatch_id, invoice_no, total - settled as due from invoice_balance where customer_id = ? and total - settled > 0 order by invoice_date, invoice_no""")
        .param(r.customerId()).query().listOfRows();
    Map<String, UUID> byNo = new LinkedHashMap<>();
    List<Allocation.Open> docs = new ArrayList<>();
    for (Map<String, Object> o : open) { byNo.put((String) o.get("invoice_no"), (UUID) o.get("dispatch_id")); docs.add(new Allocation.Open((String) o.get("invoice_no"), (BigDecimal) o.get("due"))); }
    Allocation.Result res = Allocation.oldestFirst(r.amount(), docs);
    List<Map<String, Object>> settled = new ArrayList<>();
    for (Allocation.Applied a : res.applied()) {
      jdbc.sql("insert into receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) values (current_tenant(), ?, ?, ?)").params(id, byNo.get(a.ref()), a.amount()).update();
      settled.add(Map.of("invoiceNo", a.ref(), "amount", a.amount()));
    }
    audit.record(who.getName(), "accounts.receipt", no, customer, r.mode() + " " + Credit.rupees(r.amount()) + (res.onAccount().signum() > 0 ? " (" + Credit.rupees(res.onAccount()) + " on account)" : ""), null);
    return new ReceiptView(id, no, settled, res.onAccount());
  }

  /** A wrong receipt is cancelled by someone other than who entered it, with a reason; its invoices are due again. */
  @Transactional
  public Map<String, Object> cancelReceipt(UUID id, String reason, Authentication who) {
    Map<String, Object> rc = jdbc.sql("select receipt_no, created_by from receipt where id = ?").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new AccountsNotFound("Receipt " + id + " not found"));
    if (jdbc.sql("select count(*) from receipt_cancellation where receipt_id = ?").param(id).query(Long.class).single() > 0)
      throw new AccountsRuleViolation("Receipt " + rc.get("receipt_no") + " is already cancelled");
    if (who.getName().equals(rc.get("created_by"))) throw new AccountsRuleViolation("The person who entered a receipt cannot cancel it");
    if (reason == null || reason.trim().length() < 10) throw new AccountsRuleViolation("Give the reason for cancelling (at least 10 characters)");
    jdbc.sql("insert into receipt_cancellation(receipt_id, tenant_id, cancelled_by, reason) values (?, current_tenant(), ?, ?)").params(id, who.getName(), reason.trim()).update();
    audit.record(who.getName(), "accounts.receipt.cancel", (String) rc.get("receipt_no"), null, "CANCELLED", reason.trim());
    UUID party = jdbc.sql("select party_id from receipt where id = ?").param(id).query(UUID.class).single();
    applyOnAccount(jdbc, party);
    return Map.of("id", id, "receiptNo", rc.get("receipt_no"), "status", "CANCELLED");
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> receipts(UUID plantId) {
    return jdbc.sql("""
        select rc.id, rc.receipt_no as "receiptNo", p.name as customer, rc.amount, rc.mode, rc.reference, rc.received_on as "receivedOn", rc.created_by as "createdBy",
               (select coalesce(sum(a.amount), 0) from receipt_allocation a where a.receipt_id = rc.id) as settled,
               c.cancelled_by as "cancelledBy", c.reason as "cancelReason"
        from receipt rc join party p on p.id = rc.party_id left join receipt_cancellation c on c.receipt_id = rc.id
        where rc.plant_id = ? order by rc.created_at desc limit 300""").param(plantId).query().listOfRows();
  }

  /** Invoices still due, with their age, and each customer's total. */
  @Transactional(readOnly = true)
  public Map<String, Object> receivables(UUID plantId) {
    LocalDate today = today();
    List<Map<String, Object>> rows = new ArrayList<>();
    Map<String, Ageing.Totals> byCustomer = new TreeMap<>();
    Ageing.Totals all = Ageing.Totals.zero();
    for (Map<String, Object> r : jdbc.sql("""
        select b.dispatch_id, b.invoice_no, b.invoice_date, p.name as customer, b.total, b.settled, b.total - b.settled as due
        from invoice_balance b join party p on p.id = b.customer_id where b.plant_id = ? and b.total - b.settled > 0 order by b.invoice_date, b.invoice_no""")
        .param(plantId).query().listOfRows()) {
      LocalDate d = ((Date) r.get("invoice_date")).toLocalDate();
      Ageing.Bucket bucket = Ageing.of(d, today);
      BigDecimal due = (BigDecimal) r.get("due");
      byCustomer.merge((String) r.get("customer"), Ageing.Totals.zero().add(bucket, due), (a, b) -> sum(a, b));
      all = all.add(bucket, due);
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("dispatchId", r.get("dispatch_id")); m.put("invoiceNo", r.get("invoice_no")); m.put("invoiceDate", d.toString()); m.put("customer", r.get("customer"));
      m.put("total", r.get("total")); m.put("settled", r.get("settled")); m.put("due", due); m.put("bucket", bucket.name()); m.put("days", java.time.temporal.ChronoUnit.DAYS.between(d, today));
      rows.add(m);
    }
    return Map.of("invoices", rows, "customers", ageingRows(byCustomer), "total", ageingMap(all));
  }

  // ---------------------------------------------------------------- payments

  /** Pays one seller against chosen purchase bills (oldest first). Above the threshold it waits for approval. */
  @Transactional
  public PaymentView requestPayment(PaymentRequest r, Authentication who) {
    if (r.billIds() == null || r.billIds().isEmpty()) throw new AccountsRuleViolation("Choose the bills being paid");
    String reference = Money.requireReference(r.mode(), r.reference());
    if (r.amount() == null || r.amount().signum() <= 0) throw new AccountsRuleViolation("Amount must be positive");
    List<Map<String, Object>> bills = new ArrayList<>();
    for (UUID b : r.billIds()) {
      jdbc.sql("select pg_advisory_xact_lock(hashtextextended('bill_settle:' || ?::text, 0))").param(b).query().singleRow();
      bills.add(jdbc.sql("select bill_id, bill_no, bill_date, payee, purchase_type, net_payable - paid - pending as due from bill_balance where bill_id = ? and plant_id = ?")
          .params(b, r.plantId()).query().listOfRows().stream().findFirst().orElseThrow(() -> new AccountsNotFound("Purchase bill " + b + " not found at this plant")));
    }
    String payee = (String) bills.get(0).get("payee");
    if (bills.stream().anyMatch(b -> !payee.equalsIgnoreCase((String) b.get("payee")))) throw new AccountsRuleViolation("One payment pays one seller; the bills chosen are for different sellers");
    bills.sort((a, b) -> ((Date) a.get("bill_date")).compareTo((Date) b.get("bill_date")) != 0 ? ((Date) a.get("bill_date")).compareTo((Date) b.get("bill_date"))
        : ((String) a.get("bill_no")).compareTo((String) b.get("bill_no")));
    List<Allocation.Open> docs = bills.stream().map(b -> new Allocation.Open((String) b.get("bill_no"), (BigDecimal) b.get("due"))).toList();
    Allocation.Result res = Allocation.oldestFirst(r.amount(), docs);
    if (res.onAccount().signum() > 0)
      throw new AccountsRuleViolation("Only " + Credit.rupees(r.amount().subtract(res.onAccount())) + " is due on these bills (after payments made or waiting for approval)");
    String kind = jdbc.sql("select kind from party where lower(name) = lower(?) and kind in ('FARMER','BROKER','TRADER','SUPPLIER','TRANSPORTER','AGENCY') order by kind = 'FARMER' desc limit 1").param(payee).query(String.class).optional()
        .orElse("BROKER".equals(bills.get(0).get("purchase_type")) ? "BROKER" : "OTHER");
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('cash_out:' || current_tenant()::text || lower(?), 0))").param(payee).query().singleRow();
    BigDecimal cashToday = jdbc.sql("""
        select coalesce(sum(amount), 0) from payment where lower(payee_name) = lower(?) and mode = 'CASH' and status <> 'REJECTED' and requested_at::date = ?""")
        .params(payee, Date.valueOf(today())).query(BigDecimal.class).single();
    try { Money.requireCashPaymentAllowed(r.mode(), r.amount(), cashToday, "FARMER".equals(kind)); }
    catch (AccountsRuleViolation e) {
      throw new AccountsRuleViolation(e.getMessage() + ("OTHER".equals(kind) ? ". If " + payee + " is a farmer selling his own paddy, record him as a farmer in parties" : ""));
    }
    boolean needsApproval = r.amount().compareTo(paymentThreshold()) > 0;
    String no = nextNumber("PY", r.plantId(), "payment", "payment_no");
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into payment(id, tenant_id, plant_id, payment_no, payee_name, payee_kind, amount, mode, reference, status, requested_by, paid_on)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, r.plantId(), no, payee, kind, r.amount(), r.mode(), reference, needsApproval ? "PENDING" : "PAID", who.getName(), needsApproval ? null : Date.valueOf(today())).update();
    Map<String, UUID> byNo = new LinkedHashMap<>();
    bills.forEach(b -> byNo.put((String) b.get("bill_no"), (UUID) b.get("bill_id")));
    for (Allocation.Applied a : res.applied())
      jdbc.sql("insert into payment_allocation(tenant_id, payment_id, purchase_bill_id, amount) values (current_tenant(), ?, ?, ?)").params(id, byNo.get(a.ref()), a.amount()).update();
    if (!needsApproval) markBillsPaid(id);
    audit.record(who.getName(), "accounts.payment.request", no, payee, r.mode() + " " + Credit.rupees(r.amount()) + (needsApproval ? " waiting for approval" : " paid"), null);
    return new PaymentView(id, no, needsApproval ? "PENDING" : "PAID", payee, r.amount());
  }

  @Transactional
  public PaymentView decidePayment(UUID id, Decision d, Authentication who) {
    Map<String, Object> p = jdbc.sql("select payment_no, payee_name, amount, status, requested_by from payment where id = ? for update").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new AccountsNotFound("Payment " + id + " not found"));
    if (!"PENDING".equals(p.get("status"))) throw new AccountsRuleViolation("Payment " + p.get("payment_no") + " has already been decided");
    boolean approver = who.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).anyMatch(APPROVER_ROLES::contains);
    Money.requireApproval(approver, (String) p.get("requested_by"), who.getName(), d.approve(), d.reason());
    String status = d.approve() ? "PAID" : "REJECTED";
    jdbc.sql("update payment set status = ?, decided_by = ?, decided_at = now(), decision_reason = ?, paid_on = ? where id = ?")
        .params(status, who.getName(), d.reason() == null || d.reason().isBlank() ? null : d.reason().trim(), d.approve() ? Date.valueOf(today()) : null, id).update();
    if (d.approve()) markBillsPaid(id);
    audit.record(who.getName(), d.approve() ? "accounts.payment.approve" : "accounts.payment.reject", (String) p.get("payment_no"), "PENDING", status,
        d.reason() == null || d.reason().isBlank() ? (d.approve() ? "approved" : null) : d.reason().trim());
    return new PaymentView(id, (String) p.get("payment_no"), status, (String) p.get("payee_name"), (BigDecimal) p.get("amount"));
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> payments(UUID plantId) {
    return jdbc.sql("""
        select id, payment_no as "paymentNo", payee_name as payee, payee_kind as "payeeKind", amount, mode, reference, status, requested_by as "requestedBy",
               requested_at as "requestedAt", decided_by as "decidedBy", decision_reason as "decisionReason", paid_on as "paidOn",
               (select string_agg(b.bill_no, ', ' order by b.bill_no) from payment_allocation a join purchase_bill b on b.id = a.purchase_bill_id where a.payment_id = payment.id) as bills
        from payment where plant_id = ? order by requested_at desc limit 300""").param(plantId).query().listOfRows();
  }

  /** Purchase bills with what is paid, waiting and due, aged. */
  @Transactional(readOnly = true)
  public Map<String, Object> payables(UUID plantId) {
    LocalDate today = today();
    List<Map<String, Object>> rows = new ArrayList<>();
    Ageing.Totals all = Ageing.Totals.zero();
    for (Map<String, Object> r : jdbc.sql("""
        select bill_id, bill_no, bill_date, payee, purchase_type, net_payable, paid, pending, net_payable - paid as due
        from bill_balance where plant_id = ? and net_payable - paid > 0 order by bill_date, bill_no""").param(plantId).query().listOfRows()) {
      LocalDate d = ((Date) r.get("bill_date")).toLocalDate();
      Ageing.Bucket bucket = Ageing.of(d, today);
      all = all.add(bucket, (BigDecimal) r.get("due"));
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("billId", r.get("bill_id")); m.put("billNo", r.get("bill_no")); m.put("billDate", d.toString()); m.put("payee", r.get("payee")); m.put("purchaseType", r.get("purchase_type"));
      m.put("netPayable", r.get("net_payable")); m.put("paid", r.get("paid")); m.put("pending", r.get("pending")); m.put("due", r.get("due")); m.put("bucket", bucket.name());
      rows.add(m);
    }
    return Map.of("bills", rows, "total", ageingMap(all));
  }

  // ---------------------------------------------------------------- day book and Tally

  /** Every money document of a day: invoices, purchase bills, receipts, payments made, credit and debit notes. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> dayBook(UUID plantId, LocalDate day) {
    return jdbc.sql("""
        select * from (
          select 'Sales' as type, d.invoice_no as "no", p.name as party, d.total as amount, d.created_at as at, d.created_by as "by"
            from dispatch d join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id where d.plant_id = ? and d.invoice_date = ?
          union all
          select 'Purchase', b.bill_no, t.party_name, b.net_payable, b.created_at, null
            from purchase_bill b join gate_token t on t.id = b.token_id where b.plant_id = ? and (b.created_at at time zone 'Asia/Kolkata')::date = ? and b.status <> 'CANCELLED' and b.paddy_value > 0
          union all
          select 'Receipt', rc.receipt_no, p.name, rc.amount, rc.created_at, rc.created_by
            from receipt rc join party p on p.id = rc.party_id where rc.plant_id = ? and rc.received_on = ? and not exists (select 1 from receipt_cancellation c where c.receipt_id = rc.id)
          union all
          select 'Payment', py.payment_no, py.payee_name, py.amount, py.decided_at, coalesce(py.decided_by, py.requested_by)
            from payment py where py.plant_id = ? and py.status = 'PAID' and py.paid_on = ?
          union all
          select case n.kind when 'CREDIT' then 'Credit note' else 'Debit note' end, n.note_no, p.name, n.total, n.decided_at, n.decided_by
            from sales_note n join dispatch d on d.id = n.dispatch_id join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id
            where n.plant_id = ? and n.status = 'ISSUED' and n.note_date = ?
        ) x order by at""").params(plantId, Date.valueOf(day), plantId, Date.valueOf(day), plantId, Date.valueOf(day), plantId, Date.valueOf(day), plantId, Date.valueOf(day)).query().listOfRows();
  }

  /** Tally import file for a period: sales, purchases, receipts, payments, credit and debit notes as balanced vouchers. */
  @Transactional(readOnly = true)
  public String tallyExport(UUID plantId, LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) throw new AccountsRuleViolation("Choose a period: from date on or before to date");
    if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366) throw new AccountsRuleViolation("Export at most one year at a time");
    List<TallyVoucher> vs = new ArrayList<>();
    for (Map<String, Object> d : jdbc.sql("""
        select d.id, d.invoice_no, d.invoice_date, p.name as party, d.cgst, d.sgst, d.igst, d.total, d.vehicle_no
        from dispatch d join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id
        where d.plant_id = ? and d.invoice_date between ? and ? order by d.invoice_date, d.invoice_no""").params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows()) {
      TallyVoucher v = new TallyVoucher("Sales", (String) d.get("invoice_no"), ((Date) d.get("invoice_date")).toLocalDate(), (String) d.get("party"), "Vehicle " + d.get("vehicle_no"))
          .debit((String) d.get("party"), (BigDecimal) d.get("total"));
      Map<String, BigDecimal> byLedger = new TreeMap<>();
      for (Map<String, Object> l : jdbc.sql("""
          select dl.item, dl.qty_mt, ol.rate_per_qtl, ol.gst_pct from dispatch_line dl join sales_order_line ol on ol.tenant_id = dl.tenant_id and ol.id = dl.order_line_id where dl.dispatch_id = ?""")
          .param(d.get("id")).query().listOfRows()) {
        BigDecimal taxable = new Gst.Line((String) l.get("item"), (BigDecimal) l.get("qty_mt"), (BigDecimal) l.get("rate_per_qtl"), (BigDecimal) l.get("gst_pct")).taxable();
        byLedger.merge("Sales " + ("1006".equals(Gst.hsnFor((String) l.get("item"))) ? "Rice" : "By-products") + " @" + ((BigDecimal) l.get("gst_pct")).stripTrailingZeros().toPlainString() + "%", taxable, BigDecimal::add);
      }
      byLedger.forEach(v::credit);
      v.credit("Output CGST", (BigDecimal) d.get("cgst")).credit("Output SGST", (BigDecimal) d.get("sgst")).credit("Output IGST", (BigDecimal) d.get("igst"));
      vs.add(v);
    }
    for (Map<String, Object> b : jdbc.sql("""
        select b.bill_no, (b.created_at at time zone 'Asia/Kolkata')::date as day, t.party_name, b.paddy_value, b.advance_adjusted, b.broker_commission, b.net_payable
        from purchase_bill b join gate_token t on t.id = b.token_id
        where b.plant_id = ? and (b.created_at at time zone 'Asia/Kolkata')::date between ? and ? and b.status <> 'CANCELLED' and b.paddy_value > 0 order by b.created_at""")
        .params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows()) {
      BigDecimal value = (BigDecimal) b.get("paddy_value"), adv = (BigDecimal) b.get("advance_adjusted"), net = (BigDecimal) b.get("net_payable");
      TallyVoucher v = new TallyVoucher("Purchase", (String) b.get("bill_no"), ((Date) b.get("day")).toLocalDate(), (String) b.get("party_name"), "Paddy purchase")
          .debit("Paddy Purchases", value).credit((String) b.get("party_name"), net).credit("Advances to Sellers", adv)
          .credit("Hamali Recovered", value.subtract(adv).subtract(net))
          .debit("Broker Commission", (BigDecimal) b.get("broker_commission")).credit("Broker Commission Payable", (BigDecimal) b.get("broker_commission"));
      vs.add(v);
    }
    for (Map<String, Object> rc : jdbc.sql("""
        select rc.receipt_no, rc.received_on, p.name, rc.amount, rc.mode, rc.reference from receipt rc join party p on p.id = rc.party_id
        where rc.plant_id = ? and rc.received_on between ? and ? and not exists (select 1 from receipt_cancellation c where c.receipt_id = rc.id) order by rc.received_on, rc.receipt_no""")
        .params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows())
      vs.add(new TallyVoucher("Receipt", (String) rc.get("receipt_no"), ((Date) rc.get("received_on")).toLocalDate(), (String) rc.get("name"),
          rc.get("mode") + (rc.get("reference") == null ? "" : " " + rc.get("reference")))
          .debit("CASH".equals(rc.get("mode")) ? "Cash" : "Bank", (BigDecimal) rc.get("amount")).credit((String) rc.get("name"), (BigDecimal) rc.get("amount")));
    for (Map<String, Object> py : jdbc.sql("""
        select payment_no, paid_on, payee_name, amount, mode, reference from payment where plant_id = ? and status = 'PAID' and paid_on between ? and ? order by paid_on, payment_no""")
        .params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows())
      vs.add(new TallyVoucher("Payment", (String) py.get("payment_no"), ((Date) py.get("paid_on")).toLocalDate(), (String) py.get("payee_name"),
          py.get("mode") + (py.get("reference") == null ? "" : " " + py.get("reference")))
          .debit((String) py.get("payee_name"), (BigDecimal) py.get("amount")).credit("CASH".equals(py.get("mode")) ? "Cash" : "Bank", (BigDecimal) py.get("amount")));
    for (Map<String, Object> n : jdbc.sql("""
        select n.id, n.kind, n.note_no, n.note_date, n.reason, p.name as party, n.cgst, n.sgst, n.igst, n.total, d.invoice_no
        from sales_note n join dispatch d on d.id = n.dispatch_id join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id
        where n.plant_id = ? and n.status = 'ISSUED' and n.note_date between ? and ? order by n.note_date, n.note_no""").params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows()) {
      boolean credit = "CREDIT".equals(n.get("kind"));
      TallyVoucher v = new TallyVoucher(credit ? "Credit Note" : "Debit Note", (String) n.get("note_no"), ((Date) n.get("note_date")).toLocalDate(), (String) n.get("party"),
          "Against " + n.get("invoice_no") + ": " + n.get("reason"));
      Map<String, BigDecimal> byLedger = new TreeMap<>();
      for (Map<String, Object> l : jdbc.sql("select item, gst_pct, taxable from sales_note_line where note_id = ?").param(n.get("id")).query().listOfRows())
        byLedger.merge("Sales " + ("1006".equals(Gst.hsnFor((String) l.get("item"))) ? "Rice" : "By-products") + " @" + ((BigDecimal) l.get("gst_pct")).stripTrailingZeros().toPlainString() + "%",
            (BigDecimal) l.get("taxable"), BigDecimal::add);
      if (credit) {
        v.credit((String) n.get("party"), (BigDecimal) n.get("total"));
        byLedger.forEach(v::debit);
        v.debit("Output CGST", (BigDecimal) n.get("cgst")).debit("Output SGST", (BigDecimal) n.get("sgst")).debit("Output IGST", (BigDecimal) n.get("igst"));
      } else {
        v.debit((String) n.get("party"), (BigDecimal) n.get("total"));
        byLedger.forEach(v::credit);
        v.credit("Output CGST", (BigDecimal) n.get("cgst")).credit("Output SGST", (BigDecimal) n.get("sgst")).credit("Output IGST", (BigDecimal) n.get("igst"));
      }
      vs.add(v);
    }
    String company = jdbc.sql("select name from tenant where id = current_tenant()").query(String.class).single();
    return TallyVoucher.envelope(company, vs);
  }

  /**
   * Money a customer paid in advance (receipts not yet settled against invoices) settles their open invoices, oldest
   * receipt against oldest invoice. Called after a receipt is cancelled and when a new invoice is raised, so the invoice
   * list and the customer's balance always agree.
   */
  public static void applyOnAccount(JdbcClient jdbc, UUID customerId) {
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('on_account:' || ?::text, 0))").param(customerId).query().singleRow();
    List<Map<String, Object>> credits = jdbc.sql("""
        select rc.id, rc.amount - coalesce((select sum(a.amount) from receipt_allocation a where a.receipt_id = rc.id), 0) as unapplied
        from receipt rc where rc.party_id = ? and not exists (select 1 from receipt_cancellation c where c.receipt_id = rc.id)
        order by rc.received_on, rc.receipt_no""").param(customerId).query().listOfRows();
    for (Map<String, Object> c : credits) applyCredit(jdbc, customerId, (BigDecimal) c.get("unapplied"),
        "insert into receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) values (current_tenant(), ?, ?, ?)", c.get("id"));
    // What is left of issued credit notes is the customer's credit too, applied the same way.
    for (Map<String, Object> c : jdbc.sql("""
        select n.id, n.total - coalesce((select sum(a.amount) from credit_note_allocation a where a.note_id = n.id), 0) as unapplied
        from sales_note n join dispatch d on d.id = n.dispatch_id join sales_order o on o.id = d.order_id
        where o.customer_id = ? and n.kind = 'CREDIT' and n.status = 'ISSUED' order by n.note_date, n.note_no""").param(customerId).query().listOfRows())
      applyCredit(jdbc, customerId, (BigDecimal) c.get("unapplied"),
          "insert into credit_note_allocation(tenant_id, note_id, dispatch_id, amount) values (current_tenant(), ?, ?, ?)", c.get("id"));
  }

  private static void applyCredit(JdbcClient jdbc, UUID customerId, BigDecimal left, String insert, Object sourceId) {
    if (left.signum() <= 0) return;
    List<Map<String, Object>> open = jdbc.sql("select dispatch_id, invoice_no, total - settled as due from invoice_balance where customer_id = ? and total - settled > 0 order by invoice_date, invoice_no")
        .param(customerId).query().listOfRows();
    if (open.isEmpty()) return;
    Map<String, UUID> byNo = new LinkedHashMap<>();
    List<Allocation.Open> docs = new ArrayList<>();
    for (Map<String, Object> o : open) { byNo.put((String) o.get("invoice_no"), (UUID) o.get("dispatch_id")); docs.add(new Allocation.Open((String) o.get("invoice_no"), (BigDecimal) o.get("due"))); }
    for (Allocation.Applied ap : Allocation.oldestFirst(left, docs).applied()) jdbc.sql(insert).params(sourceId, byNo.get(ap.ref()), ap.amount()).update();
  }

  // ---------------------------------------------------------------- helpers

  private void markBillsPaid(UUID paymentId) {
    jdbc.sql("""
        update purchase_bill b set status = 'PAID'
        where b.id in (select purchase_bill_id from payment_allocation where payment_id = ?)
          and (select paid from bill_balance where bill_id = b.id) >= b.net_payable""").param(paymentId).update();
  }

  private String nextNumber(String kind, UUID plantId, String table, String column) {
    String plant = jdbc.sql("select code from plant where id = ?").param(plantId).query(String.class).optional().orElseThrow(() -> new AccountsRuleViolation("Unknown plant " + plantId));
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended(? || ':' || current_tenant()::text, 0))").param(kind).query().singleRow();
    String prefix = kind + "-" + plant + "-";
    int next = jdbc.sql("select coalesce(max(substring(" + column + " from '([0-9]+)$')::int), 0) + 1 from " + table + " where " + column + " like ?")
        .param(prefix + "%").query(Integer.class).single();
    return prefix + String.format("%05d", next);
  }

  private BigDecimal paymentThreshold() {
    return jdbc.sql("select value ->> 'paymentApprovalInr' from tenant_setting where key = 'accounts'").query(String.class).optional()
        .filter(v -> v != null && !v.isBlank()).map(BigDecimal::new).orElse(DEFAULT_PAYMENT_APPROVAL);
  }

  private static Ageing.Totals sum(Ageing.Totals a, Ageing.Totals b) {
    return new Ageing.Totals(a.d0to30().add(b.d0to30()), a.d31to60().add(b.d31to60()), a.d61to90().add(b.d61to90()), a.over90().add(b.over90()));
  }

  private static Map<String, Object> ageingMap(Ageing.Totals t) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("d0to30", t.d0to30()); m.put("d31to60", t.d31to60()); m.put("d61to90", t.d61to90()); m.put("over90", t.over90()); m.put("total", t.total());
    return m;
  }

  private static List<Map<String, Object>> ageingRows(Map<String, Ageing.Totals> by) {
    List<Map<String, Object>> out = new ArrayList<>();
    by.forEach((k, t) -> { Map<String, Object> m = ageingMap(t); m.put("customer", k); out.add(m); });
    return out;
  }

  public static class AccountsNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public AccountsNotFound(String message) { super(message); }
  }
}
