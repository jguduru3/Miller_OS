package in.millos.app.sales;

import in.millos.app.audit.AuditService;
import in.millos.domain.sales.Credit;
import in.millos.domain.sales.Dispatching;
import in.millos.domain.sales.Gst;
import in.millos.domain.sales.SalesRuleViolation;
import in.millos.domain.sales.VehicleNumber;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
 * Sales orders and dispatch. Orders carry GST and pass a credit check on confirmation; a dispatch is a tax invoice that
 * takes stock out, never beyond the order, rice only from QC-released lots, with an e-way bill above ₹50,000.
 * Mill setting 'compliance': {"mode": "MANUAL" | "TEST" | "LIVE"} (MANUAL: e-way bill number entered from the portal;
 * TEST: numbers simulated and marked TEST; LIVE: needs GSP credentials, not available yet).
 */
@Service
public class SalesService {
  static final Set<String> APPROVER_ROLES = Set.of("OWNER", "MILL_MANAGER");
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public SalesService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record CustomerRequest(UUID id, String name, String gstin, String stateCode, BigDecimal creditLimitInr, String phone, String address) {}
  public record LineRequest(String item, BigDecimal qtyMt, BigDecimal ratePerQtl, BigDecimal gstPct) {}
  public record OrderRequest(UUID plantId, UUID customerId, List<LineRequest> lines, boolean quotation) {}
  public record ConfirmRequest(String creditReason) {}
  public record DispatchLineRequest(Long orderLineId, BigDecimal qtyMt, String location, UUID lotId, Integer bags) {
    /** Without a bag count (clients before bags were recorded). */
    public DispatchLineRequest(Long orderLineId, BigDecimal qtyMt, String location, UUID lotId) { this(orderLineId, qtyMt, location, lotId, null); }
  }
  public record DispatchRequest(UUID orderId, String vehicleNo, String transporter, Integer distanceKm, String ewayBillNo, List<DispatchLineRequest> lines) {}
  public record OrderView(UUID id, String orderNo, String status, BigDecimal total, boolean creditOverride, String notice) {
    OrderView(UUID id, String orderNo, String status, BigDecimal total, boolean creditOverride) { this(id, orderNo, status, total, creditOverride, null); }
  }
  public record DispatchView(UUID id, String invoiceNo, BigDecimal total, String ewayBillNo, String irn, String complianceMode, String orderStatus) {}

  // ---------------------------------------------------------------- customers

  @Transactional
  public Map<String, Object> saveCustomer(CustomerRequest r, Authentication who) {
    if (r.name() == null || r.name().isBlank()) throw new SalesRuleViolation("Customer name is required");
    String gstin = r.gstin() == null || r.gstin().isBlank() ? null : r.gstin().trim().toUpperCase();
    if (gstin != null && !gstin.matches("\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]")) throw new SalesRuleViolation("GSTIN must be 15 characters, for example 03AAACV1234E1Z5");
    String state = r.stateCode() == null || r.stateCode().isBlank() ? (gstin == null ? null : gstin.substring(0, 2)) : r.stateCode().trim();
    if (state == null || !state.matches("\\d{2}")) throw new SalesRuleViolation("Give the customer's GST state code (two digits, for example 27 for Maharashtra)");
    if (gstin != null && !gstin.startsWith(state)) throw new SalesRuleViolation("The GSTIN belongs to state " + gstin.substring(0, 2) + ", not " + state);
    if (r.creditLimitInr() != null && r.creditLimitInr().signum() < 0) throw new SalesRuleViolation("Credit limit cannot be negative");
    UUID id = r.id() != null ? r.id() : UUID.randomUUID();
    int n = r.id() == null ? 0 : jdbc.sql("update party set name = ?, gstin = ?, state_code = ?, credit_limit_inr = ?, phone = ?, address = ? where id = ? and kind = 'CUSTOMER'")
        .params(r.name().trim(), gstin, state, r.creditLimitInr(), r.phone(), r.address(), id).update();
    if (n == 0) jdbc.sql("insert into party(id, tenant_id, kind, name, gstin, state_code, credit_limit_inr, phone, address) values (?, current_tenant(), 'CUSTOMER', ?, ?, ?, ?, ?, ?)")
        .params(id, r.name().trim(), gstin, state, r.creditLimitInr(), r.phone(), r.address()).update();
    audit.record(who.getName(), "sales.customer.save", r.name().trim(), null, "limit " + (r.creditLimitInr() == null ? "cash" : r.creditLimitInr().toPlainString()), null);
    return Map.of("id", id, "name", r.name().trim(), "stateCode", state);
  }

  /** Customers with what they owe: invoices less receipts (a receipt on account counts as paid in advance). */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> customers() {
    return jdbc.sql("""
        select p.id, p.name, p.gstin, p.state_code as "stateCode", p.credit_limit_inr as "creditLimitInr", p.phone, p.address,
               coalesce(ci.outstanding, 0) as "outstanding", coalesce(ci.invoiced, 0) as "invoiced", coalesce(ci.received, 0) as "received", ci.last_invoice as "lastInvoice"
        from party p left join customer_invoiced ci on ci.customer_id = p.id where p.kind = 'CUSTOMER' order by p.name""").query().listOfRows();
  }

  // ---------------------------------------------------------------- orders

  @Transactional
  public OrderView createOrder(OrderRequest r, Authentication who) {
    Map<String, Object> cust = customer(r.customerId());
    String plantCode = plantCode(r.plantId());
    List<Gst.Line> lines = lines(r.lines());
    Gst.Totals tot = Gst.of(lines, millState(), (String) cust.get("state_code"));
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('so_no:' || current_tenant()::text, 0))").query().singleRow();
    String prefix = "SO-" + plantCode + "-";
    int next = jdbc.sql("select coalesce(max(substring(order_no from '([0-9]+)$')::int), 0) + 1 from sales_order where order_no like ?").param(prefix + "%").query(Integer.class).single();
    String orderNo = prefix + String.format("%05d", next);
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by)
        values (?, current_tenant(), ?, ?, ?, ?, 'QUOTATION', ?, ?, ?, ?, ?, ?)""")
        .params(id, r.plantId(), orderNo, r.customerId(), cust.get("state_code"), tot.taxable(), tot.cgst(), tot.sgst(), tot.igst(), tot.total(), who.getName()).update();
    for (int i = 0; i < lines.size(); i++) {
      Gst.Line l = lines.get(i);
      jdbc.sql("insert into sales_order_line(tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) values (current_tenant(), ?, ?, ?, ?, ?, ?)")
          .params(id, i + 1, l.item(), l.qtyMt(), l.ratePerQtl(), l.gstPct()).update();
    }
    audit.record(who.getName(), "sales.order.create", orderNo, null, cust.get("name") + " · " + tot.total().toPlainString(), null);
    if (r.quotation()) return new OrderView(id, orderNo, "QUOTATION", tot.total(), false);
    try {
      return confirm(id, null, who);
    } catch (SalesRuleViolation over) {
      // The credit check refuses before anything is written: keep the order as a quotation for the owner to approve.
      return new OrderView(id, orderNo, "QUOTATION", tot.total(), false, over.getMessage());
    }
  }

  /**
   * Confirms an order after the credit check: exposure = invoiced less received + value still to dispatch on other confirmed
   * orders + this order. Over the limit only the owner or mill manager (not the person who took the order) confirms, with a reason.
   */
  @Transactional
  public OrderView confirm(UUID orderId, ConfirmRequest r, Authentication who) {
    Map<String, Object> o = jdbc.sql("select order_no, customer_id, status, total, created_by from sales_order where id = ? for update").param(orderId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new SalesNotFound("Order " + orderId + " not found"));
    if (!"QUOTATION".equals(o.get("status"))) throw new SalesRuleViolation("Order " + o.get("order_no") + " is " + o.get("status") + ", not a quotation");
    UUID customerId = (UUID) o.get("customer_id");
    Map<String, Object> cust = customer(customerId);
    BigDecimal invoiced = jdbc.sql("select coalesce(sum(outstanding), 0) from customer_invoiced where customer_id = ?").param(customerId).query(BigDecimal.class).single();
    BigDecimal openOrders = jdbc.sql("""
        select coalesce(sum((l.qty_mt - l.dispatched_mt) * 10 * l.rate_per_qtl * (1 + l.gst_pct / 100)), 0)
        from sales_order_line l join sales_order s on s.id = l.order_id where s.customer_id = ? and s.status = 'CONFIRMED'""").param(customerId).query(BigDecimal.class).single();
    BigDecimal total = (BigDecimal) o.get("total");
    Credit.Check c = Credit.check((BigDecimal) cust.get("credit_limit_inr"), invoiced.add(openOrders), total);
    String reason = r == null ? null : r.creditReason();
    boolean override = false;
    if (!c.withinLimit()) {
      boolean approver = roles(who).stream().anyMatch(APPROVER_ROLES::contains);
      if (!approver || reason == null) {
        throw new SalesRuleViolation("Order " + o.get("order_no") + " takes " + cust.get("name") + " to " + Credit.rupees(c.exposure())
            + (c.limit() == null ? " while they still owe money as a cash customer" : " against a limit of " + Credit.rupees(c.limit()))
            + "; the owner or mill manager must approve it with a reason");
      }
      Credit.requireOverride(true, (String) o.get("created_by"), who.getName(), reason);
      override = true;
    }
    jdbc.sql("update sales_order set status = 'CONFIRMED', confirmed_at = now(), credit_override_by = ?, credit_override_reason = ?, version = version + 1 where id = ?")
        .params(override ? who.getName() : null, override ? reason.trim() : null, orderId).update();
    audit.record(who.getName(), override ? "sales.order.credit.override" : "sales.order.confirm", (String) o.get("order_no"), "QUOTATION", "CONFIRMED", override ? reason.trim() : null);
    return new OrderView(orderId, (String) o.get("order_no"), "CONFIRMED", total, override);
  }

  /** An order with nothing dispatched can be cancelled, with a reason. */
  @Transactional
  public OrderView cancel(UUID orderId, String reason, Authentication who) {
    Map<String, Object> o = jdbc.sql("select order_no, status, total from sales_order where id = ? for update").param(orderId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new SalesNotFound("Order " + orderId + " not found"));
    if (reason == null || reason.isBlank()) throw new SalesRuleViolation("Give the reason for cancelling");
    if (!Set.of("QUOTATION", "CONFIRMED").contains(o.get("status"))) throw new SalesRuleViolation("Order " + o.get("order_no") + " is " + o.get("status"));
    if (jdbc.sql("select count(*) from dispatch where order_id = ?").param(orderId).query(Long.class).single() > 0)
      throw new SalesRuleViolation("Order " + o.get("order_no") + " has dispatches; close it instead of cancelling");
    jdbc.sql("update sales_order set status = 'CANCELLED', cancel_reason = ?, version = version + 1 where id = ?").params(reason.trim(), orderId).update();
    audit.record(who.getName(), "sales.order.cancel", (String) o.get("order_no"), (String) o.get("status"), "CANCELLED", reason.trim());
    return new OrderView(orderId, (String) o.get("order_no"), "CANCELLED", (BigDecimal) o.get("total"), false);
  }

  // ---------------------------------------------------------------- dispatch

  /** Dispatch against a confirmed order: one tax invoice, stock out, quantities and QC checked, e-way bill as required. */
  @Transactional
  public DispatchView dispatch(DispatchRequest r, Authentication who) {
    Map<String, Object> o = jdbc.sql("""
        select s.order_no, s.status, s.plant_id, s.place_of_supply, p.code as plant_code from sales_order s join plant p on p.id = s.plant_id
        where s.id = ? for update of s""").param(r.orderId()).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new SalesNotFound("Order " + r.orderId() + " not found"));
    if (!"CONFIRMED".equals(o.get("status"))) throw new SalesRuleViolation("Order " + o.get("order_no") + " is " + o.get("status") + "; only a confirmed order can be dispatched");
    String vehicle = VehicleNumber.normalise(r.vehicleNo());
    if (r.lines() == null || r.lines().isEmpty()) throw new SalesRuleViolation("Choose what is loaded on the vehicle");
    List<Gst.Line> taxLines = new ArrayList<>();
    List<Object[]> rows = new ArrayList<>();
    for (DispatchLineRequest d : r.lines()) {
      Map<String, Object> l = jdbc.sql("select id, item, qty_mt, dispatched_mt, rate_per_qtl, gst_pct from sales_order_line where id = ? and order_id = ?")
          .params(d.orderLineId(), r.orderId()).query().listOfRows().stream().findFirst()
          .orElseThrow(() -> new SalesRuleViolation("Line " + d.orderLineId() + " is not on order " + o.get("order_no")));
      String item = (String) l.get("item");
      Dispatching.requireQuantity(item, d.qtyMt(), ((BigDecimal) l.get("qty_mt")).subtract((BigDecimal) l.get("dispatched_mt")));
      if (d.location() == null || d.location().isBlank()) throw new SalesRuleViolation("Choose where the " + item + " is loaded from");
      String lotNo = null, lotState = null;
      if (d.lotId() != null) {
        lotNo = jdbc.sql("select lot_no from production_lot where id = ?").param(d.lotId()).query(String.class).optional().orElseThrow(() -> new SalesRuleViolation("Unknown lot " + d.lotId()));
        lotState = jdbc.sql("select qc_lot_state(?)").param(d.lotId()).query(String.class).single();
      }
      Dispatching.requireQc(item, lotNo, lotState);
      taxLines.add(new Gst.Line(item, d.qtyMt(), (BigDecimal) l.get("rate_per_qtl"), (BigDecimal) l.get("gst_pct")));
      Dispatching.requireBags(item, d.qtyMt(), d.bags());
      rows.add(new Object[]{d.orderLineId(), d.location().trim(), item, d.lotId(), d.qtyMt(), lotNo, d.bags()});
    }
    Gst.Totals tot = Gst.of(taxLines, millState(), (String) o.get("place_of_supply"));

    LocalDate today = LocalDate.now(clock.withZone(INDIA));
    String fy = Dispatching.financialYear(today);
    String plantCode = (String) o.get("plant_code");
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('invoice_no:' || current_tenant()::text || ':' || ?, 0))").param(plantCode + fy).query().singleRow();
    String prefix = plantCode + "/" + fy + "/";
    int seq = jdbc.sql("select coalesce(max(substring(invoice_no from '([0-9]+)$')::int), 0) + 1 from dispatch where invoice_no like ?").param(prefix + "%").query(Integer.class).single();
    String invoiceNo = Dispatching.invoiceNumber(plantCode, today, seq);

    String mode = complianceMode();
    String eway = null, irn = null;
    Timestamp validUntil = null;
    boolean needsEway = Dispatching.needsEwayBill(tot.total());
    switch (mode) {
      case "LIVE" -> throw new SalesRuleViolation("Live e-way bill and e-invoice filing needs the mill's GSP credentials, which are not set up yet; use MANUAL mode and enter the e-way bill number from the portal");
      case "TEST" -> {
        String gstin = jdbc.sql("select gstin from tenant where id = current_tenant()").query(String.class).optional().orElse(null);
        if (gstin == null) throw new SalesRuleViolation("Set the mill's GSTIN before generating test e-invoices");
        irn = Dispatching.irn(gstin, "20" + fy.substring(0, 2) + "-" + fy.substring(3), "INV", invoiceNo);
        if (needsEway) eway = "9" + irn.replaceAll("[^0-9]", "").concat("00000000000").substring(0, 11);
      }
      default -> { if (needsEway) eway = Dispatching.requireEwayNumber(r.ewayBillNo()); else if (r.ewayBillNo() != null && !r.ewayBillNo().isBlank()) eway = Dispatching.requireEwayNumber(r.ewayBillNo()); }
    }
    if (eway != null && r.distanceKm() != null)
      validUntil = Timestamp.from(Instant.now(clock).plus(Dispatching.ewayValidityDays(r.distanceKm()), ChronoUnit.DAYS));
    else if (eway != null && needsEway) throw new SalesRuleViolation("Give the distance in km to work out how long the e-way bill is valid");

    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, transporter, distance_km, eway_bill_no, eway_valid_until, irn,
                             compliance_mode, taxable, cgst, sgst, igst, total, created_by)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, o.get("plant_id"), r.orderId(), invoiceNo, java.sql.Date.valueOf(today), vehicle, r.transporter(), r.distanceKm(), eway, validUntil, irn, mode,
            tot.taxable(), tot.cgst(), tot.sgst(), tot.igst(), tot.total(), who.getName()).update();
    for (Object[] row : rows) {
      jdbc.sql("insert into dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, lot_id, qty_mt, bags) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?)")
          .params(id, row[0], row[1], row[2], row[3], row[4], row[6]).update();
      jdbc.sql("insert into stock_ledger(tenant_id, plant_id, location, item, lot_ref, movement, qty_mt, bags, reference) values (current_tenant(), ?, ?, ?, ?, 'DISPATCH', ?, ?, ?)")
          .params(o.get("plant_id"), row[1], row[2], row[5], ((BigDecimal) row[4]).negate(), row[6] == null ? null : -((Integer) row[6]), "Invoice " + invoiceNo).update();
    }
    // Money the customer paid in advance settles the new invoice straight away.
    UUID customerId = jdbc.sql("select customer_id from sales_order where id = ?").param(r.orderId()).query(UUID.class).single();
    in.millos.app.accounts.AccountsService.applyOnAccount(jdbc, customerId);
    boolean complete = jdbc.sql("select bool_and(dispatched_mt = qty_mt) from sales_order_line where order_id = ?").param(r.orderId()).query(Boolean.class).single();
    if (complete) jdbc.sql("update sales_order set status = 'CLOSED', version = version + 1 where id = ?").param(r.orderId()).update();
    audit.record(who.getName(), "sales.dispatch", invoiceNo, (String) o.get("order_no"), vehicle + " · " + tot.total().toPlainString() + (eway == null ? "" : " · EWB " + eway), null);
    return new DispatchView(id, invoiceNo, tot.total(), eway, irn, mode, complete ? "CLOSED" : "CONFIRMED");
  }

  // ---------------------------------------------------------------- reads

  @Transactional(readOnly = true)
  public List<Map<String, Object>> orders(UUID plantId, String status) {
    return jdbc.sql("""
        select s.id, s.order_no as "orderNo", s.status, p.name as customer, s.total, s.created_by as "createdBy", s.created_at as "createdAt",
               s.credit_override_by as "creditOverrideBy",
               (select coalesce(sum(qty_mt), 0) from sales_order_line l where l.order_id = s.id) as "orderedMt",
               (select coalesce(sum(dispatched_mt), 0) from sales_order_line l where l.order_id = s.id) as "dispatchedMt"
        from sales_order s join party p on p.id = s.customer_id
        where s.plant_id = ? and (?::text is null or s.status = ?::text) order by s.created_at desc limit 300""").params(plantId, status, status).query().listOfRows();
  }

  @Transactional(readOnly = true)
  public Map<String, Object> order(UUID id) {
    Map<String, Object> o = jdbc.sql("""
        select s.id, s.order_no as "orderNo", s.status, s.customer_id as "customerId", p.name as customer, p.gstin, s.place_of_supply as "placeOfSupply",
               s.taxable, s.cgst, s.sgst, s.igst, s.total, s.created_by as "createdBy", s.created_at as "createdAt", s.credit_override_by as "creditOverrideBy",
               s.credit_override_reason as "creditOverrideReason", s.cancel_reason as "cancelReason"
        from sales_order s join party p on p.id = s.customer_id where s.id = ?""").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new SalesNotFound("Order " + id + " not found"));
    Map<String, Object> out = new LinkedHashMap<>(o);
    out.put("lines", jdbc.sql("select id, line_no as \"lineNo\", item, qty_mt as \"qtyMt\", rate_per_qtl as \"ratePerQtl\", gst_pct as \"gstPct\", dispatched_mt as \"dispatchedMt\" from sales_order_line where order_id = ? order by line_no")
        .param(id).query().listOfRows());
    out.put("dispatches", jdbc.sql("select id, invoice_no as \"invoiceNo\", invoice_date as \"invoiceDate\", vehicle_no as \"vehicleNo\", eway_bill_no as \"ewayBillNo\", total, compliance_mode as \"complianceMode\" from dispatch where order_id = ? order by created_at")
        .param(id).query().listOfRows());
    return out;
  }

  /** Everything a printed tax invoice needs: seller, buyer, lines with HSN and tax, e-way bill and IRN. */
  @Transactional(readOnly = true)
  public Map<String, Object> invoice(UUID dispatchId) {
    Map<String, Object> d = jdbc.sql("""
        select d.id, d.invoice_no as "invoiceNo", d.invoice_date as "invoiceDate", d.vehicle_no as "vehicleNo", d.transporter, d.distance_km as "distanceKm",
               d.eway_bill_no as "ewayBillNo", d.eway_valid_until as "ewayValidUntil", d.irn, d.compliance_mode as "complianceMode",
               d.taxable, d.cgst, d.sgst, d.igst, d.total, s.order_no as "orderNo", s.place_of_supply as "placeOfSupply",
               t.name as seller, t.gstin as "sellerGstin", t.state_code as "sellerState", pl.name as plant,
               p.name as buyer, p.gstin as "buyerGstin", p.state_code as "buyerState", p.address as "buyerAddress"
        from dispatch d join sales_order s on s.id = d.order_id join party p on p.id = s.customer_id join tenant t on t.id = d.tenant_id join plant pl on pl.id = d.plant_id
        where d.id = ?""").param(dispatchId).query().listOfRows().stream().findFirst().orElseThrow(() -> new SalesNotFound("Invoice " + dispatchId + " not found"));
    Map<String, Object> out = new LinkedHashMap<>(d);
    List<Map<String, Object>> lines = new ArrayList<>();
    for (Map<String, Object> l : jdbc.sql("""
        select dl.item, dl.qty_mt as "qtyMt", ol.rate_per_qtl as "ratePerQtl", ol.gst_pct as "gstPct", pl.lot_no as "lotNo"
        from dispatch_line dl join sales_order_line ol on ol.tenant_id = dl.tenant_id and ol.id = dl.order_line_id left join production_lot pl on pl.id = dl.lot_id
        where dl.dispatch_id = ? order by dl.id""").param(dispatchId).query().listOfRows()) {
      Map<String, Object> m = new LinkedHashMap<>(l);
      m.put("hsn", Gst.hsnFor((String) l.get("item")));
      m.put("taxable", new Gst.Line((String) l.get("item"), (BigDecimal) l.get("qtyMt"), (BigDecimal) l.get("ratePerQtl"), (BigDecimal) l.get("gstPct")).taxable());
      lines.add(m);
    }
    out.put("lines", lines);
    return out;
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> dispatches(UUID plantId) {
    return jdbc.sql("""
        select d.id, d.invoice_no as "invoiceNo", d.invoice_date as "invoiceDate", p.name as customer, d.vehicle_no as "vehicleNo", d.eway_bill_no as "ewayBillNo",
               d.total, d.compliance_mode as "complianceMode", s.order_no as "orderNo"
        from dispatch d join sales_order s on s.id = d.order_id join party p on p.id = s.customer_id where d.plant_id = ? order by d.created_at desc limit 300""")
        .param(plantId).query().listOfRows();
  }

  // ---------------------------------------------------------------- helpers

  private List<Gst.Line> lines(List<LineRequest> ls) {
    if (ls == null || ls.isEmpty()) throw new SalesRuleViolation("Add at least one line");
    List<Gst.Line> out = new ArrayList<>();
    for (LineRequest l : ls) out.add(new Gst.Line(l.item() == null ? null : l.item().trim(), l.qtyMt(), l.ratePerQtl(), l.gstPct() == null ? new BigDecimal("5") : l.gstPct()));
    return out;
  }

  private Map<String, Object> customer(UUID id) {
    Map<String, Object> c = jdbc.sql("select name, state_code, credit_limit_inr from party where id = ? and kind = 'CUSTOMER'").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new SalesNotFound("Customer " + id + " not found"));
    if (c.get("state_code") == null) throw new SalesRuleViolation("Set " + c.get("name") + "'s GST state code first");
    return c;
  }

  private String millState() {
    return jdbc.sql("select state_code from tenant where id = current_tenant()").query(String.class).optional()
        .filter(s -> s != null && s.matches("\\d{2}")).orElseThrow(() -> new SalesRuleViolation("Set the mill's GST state code before raising orders"));
  }

  private String plantCode(UUID plantId) {
    return jdbc.sql("select code from plant where id = ?").param(plantId).query(String.class).optional().orElseThrow(() -> new SalesRuleViolation("Unknown plant " + plantId));
  }

  private String complianceMode() {
    String m = jdbc.sql("select value ->> 'mode' from tenant_setting where key = 'compliance'").query(String.class).optional().orElse(null);
    String mode = m == null || m.isBlank() ? "MANUAL" : m.trim().toUpperCase();
    if (!Set.of("MANUAL", "TEST", "LIVE").contains(mode)) throw new SalesRuleViolation("Compliance mode '" + m + "' is not MANUAL, TEST or LIVE; fix the mill's compliance setting");
    return mode;
  }

  private static Set<String> roles(Authentication who) {
    Set<String> r = new java.util.HashSet<>();
    who.getAuthorities().forEach(g -> r.add(g.getAuthority().replaceFirst("^ROLE_", "")));
    return r;
  }

  public static class SalesNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public SalesNotFound(String message) { super(message); }
  }
}
