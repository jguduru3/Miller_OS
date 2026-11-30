package in.millos.app.sales;

import in.millos.app.accounts.AccountsService;
import in.millos.app.audit.AuditService;
import in.millos.domain.accounts.Allocation;
import in.millos.domain.sales.Dispatching;
import in.millos.domain.sales.Gst;
import in.millos.domain.sales.Notes;
import in.millos.domain.sales.SalesRuleViolation;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Credit and debit notes against tax invoices: asked for by sales, issued or rejected by the owner or mill manager. On
 * issue a note is numbered and dated; goods returned go back into stock; a credit note settles the invoice (then the
 * customer's other open invoices, oldest first; the rest stays as the customer's credit); a debit note adds to the invoice
 * and money the customer has on account settles it.
 */
@Service
public class NotesService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public NotesService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record LineChange(Long lineId, BigDecimal qtyMt, BigDecimal ratePerQtl) {}
  public record NoteRequest(UUID dispatchId, String kind, String reasonCode, String reason, String returnLocation, List<LineChange> lines) {}
  public record Decision(boolean approve, String reason) {}

  private LocalDate today() { return LocalDate.now(clock.withZone(INDIA)); }

  private Map<String, Object> invoiceRow(UUID dispatchId) {
    return jdbc.sql("""
        select d.id, d.plant_id, d.invoice_no, d.invoice_date, d.total, o.place_of_supply, o.customer_id, p.name as customer, p.code as plant_code
        from dispatch d join sales_order o on o.id = d.order_id join plant p on p.id = d.plant_id where d.id = ?""").param(dispatchId)
        .query().listOfRows().stream().findFirst().orElseThrow(() -> new SalesService.SalesNotFound("Invoice " + dispatchId + " not found"));
  }

  /** The invoice's lines with what issued notes have already done to them. */
  List<Notes.InvoiceLine> invoiceLines(UUID dispatchId) {
    return jdbc.sql("""
        select dl.id, dl.item, dl.qty_mt, ol.rate_per_qtl, ol.gst_pct,
               coalesce((select sum(nl.taxable) from sales_note_line nl join sales_note n on n.id = nl.note_id where nl.dispatch_line_id = dl.id and n.status = 'ISSUED' and n.kind = 'CREDIT'), 0) as credited,
               coalesce((select sum(nl.taxable) from sales_note_line nl join sales_note n on n.id = nl.note_id where nl.dispatch_line_id = dl.id and n.status = 'ISSUED' and n.kind = 'DEBIT'), 0) as debited,
               coalesce((select sum(nl.qty_mt) from sales_note_line nl join sales_note n on n.id = nl.note_id where nl.dispatch_line_id = dl.id and n.status = 'ISSUED' and n.reason_code = 'RETURN'), 0) as returned
        from dispatch_line dl join sales_order_line ol on ol.tenant_id = dl.tenant_id and ol.id = dl.order_line_id where dl.dispatch_id = ? order by dl.id""")
        .param(dispatchId).query().listOfRows().stream().map(r -> new Notes.InvoiceLine(((Number) r.get("id")).longValue(), (String) r.get("item"), (BigDecimal) r.get("qty_mt"),
            (BigDecimal) r.get("rate_per_qtl"), (BigDecimal) r.get("gst_pct"), (BigDecimal) r.get("credited"), (BigDecimal) r.get("debited"), (BigDecimal) r.get("returned"))).toList();
  }

  private String millState() {
    return jdbc.sql("select state_code from tenant where id = current_tenant()").query(String.class).optional()
        .orElseThrow(() -> new SalesRuleViolation("Set the mill's state before raising notes"));
  }

  @Transactional(readOnly = true)
  public Map<String, Object> invoice(UUID dispatchId) {
    Map<String, Object> d = invoiceRow(dispatchId);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("dispatchId", dispatchId); out.put("invoiceNo", d.get("invoice_no")); out.put("invoiceDate", d.get("invoice_date").toString()); out.put("customer", d.get("customer"));
    out.put("total", d.get("total")); out.put("creditNoteDeadline", Notes.creditNoteDeadline(((Date) d.get("invoice_date")).toLocalDate()).toString());
    out.put("lines", invoiceLines(dispatchId));
    return out;
  }

  @Transactional
  public Map<String, Object> request(NoteRequest r, Authentication who) {
    String kind = r.kind() == null ? null : r.kind().trim().toUpperCase(), code = r.reasonCode() == null ? null : r.reasonCode().trim().toUpperCase();
    Notes.requireReason(kind, code, r.reason());
    Map<String, Object> d = invoiceRow(r.dispatchId());
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('notes:' || ?::text, 0))").param(r.dispatchId()).query().singleRow();
    if (jdbc.sql("select count(*) from sales_note where dispatch_id = ? and status = 'REQUESTED'").param(r.dispatchId()).query(Long.class).single() > 0)
      throw new SalesRuleViolation("A note for " + d.get("invoice_no") + " is already waiting for approval; decide it first");
    String location = null;
    if ("RETURN".equals(code)) {
      location = r.returnLocation() == null ? null : r.returnLocation().trim();
      if (location == null || jdbc.sql("select count(*) from stock_location where plant_id = ? and code = ? and active").params(d.get("plant_id"), location).query(Long.class).single() == 0)
        throw new SalesRuleViolation("Choose the location the returned goods go into");
    }
    List<Notes.Change> changes = (r.lines() == null ? List.<LineChange>of() : r.lines()).stream()
        .map(c -> new Notes.Change(c.lineId() == null ? -1 : c.lineId(), c.qtyMt(), c.ratePerQtl())).toList();
    List<Gst.Line> lines = Notes.lines(kind, code, ((Date) d.get("invoice_date")).toLocalDate(), today(), invoiceLines(r.dispatchId()), changes);
    Gst.Totals t = Gst.of(lines, millState(), (String) d.get("place_of_supply"));
    UUID id = UUID.randomUUID();
    jdbc.sql("""
        insert into sales_note(id, tenant_id, plant_id, dispatch_id, kind, reason_code, reason, return_location, taxable, cgst, sgst, igst, total, requested_by)
        values (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
        .params(id, d.get("plant_id"), r.dispatchId(), kind, code, r.reason().trim(), location, t.taxable(), t.cgst(), t.sgst(), t.igst(), t.total(), who.getName()).update();
    for (int i = 0; i < lines.size(); i++) {
      Gst.Line l = lines.get(i);
      jdbc.sql("insert into sales_note_line(tenant_id, note_id, dispatch_line_id, item, qty_mt, rate_per_qtl, gst_pct, taxable) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?)")
          .params(id, changes.get(i).lineId(), l.item(), l.qtyMt(), l.ratePerQtl(), l.gstPct(), l.taxable()).update();
    }
    audit.record(who.getName(), "sales.note.request", (String) d.get("invoice_no"), null, kind + " " + code + " ₹" + t.total().toPlainString(), r.reason().trim());
    return Map.of("id", id, "total", t.total(), "status", "REQUESTED");
  }

  @Transactional
  public Map<String, Object> decide(UUID noteId, Decision dec, Authentication who) {
    Map<String, Object> n = jdbc.sql("select * from sales_note where id = ? for update").param(noteId).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new SalesService.SalesNotFound("Note " + noteId + " not found"));
    if (!"REQUESTED".equals(n.get("status"))) throw new SalesRuleViolation("This note is already decided");
    Notes.requireApprover((String) n.get("requested_by"), who.getName());
    UUID dispatchId = (UUID) n.get("dispatch_id");
    Map<String, Object> d = invoiceRow(dispatchId);
    if (!dec.approve()) {
      if (dec.reason() == null || dec.reason().trim().length() < 5) throw new SalesRuleViolation("Give the reason for rejecting the note");
      jdbc.sql("update sales_note set status = 'REJECTED', decided_by = ?, decided_at = now(), decision_reason = ? where id = ?").params(who.getName(), dec.reason().trim(), noteId).update();
      audit.record(who.getName(), "sales.note.reject", (String) d.get("invoice_no"), "REQUESTED", "REJECTED", dec.reason().trim());
      return Map.of("id", noteId, "status", "REJECTED");
    }
    String kind = (String) n.get("kind"), code = (String) n.get("reason_code");
    // Check again against the invoice as it stands now: other notes may have been issued since this one was asked for.
    List<Map<String, Object>> nl = jdbc.sql("select dispatch_line_id, item, qty_mt, rate_per_qtl from sales_note_line where note_id = ? order by id").param(noteId).query().listOfRows();
    Notes.lines(kind, code, ((Date) d.get("invoice_date")).toLocalDate(), today(), invoiceLines(dispatchId),
        nl.stream().map(x -> new Notes.Change(((Number) x.get("dispatch_line_id")).longValue(), (BigDecimal) x.get("qty_mt"), (BigDecimal) x.get("rate_per_qtl"))).toList());

    LocalDate today = today();
    String plantCode = (String) d.get("plant_code"), fy = Dispatching.financialYear(today);
    String series = plantCode + "/" + fy + "/" + ("CREDIT".equals(kind) ? "C" : "D");
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('note_no:' || current_tenant()::text || ':' || ?, 0))").param(series).query().singleRow();
    int seq = jdbc.sql("select coalesce(max(substring(note_no from '([0-9]+)$')::int), 0) + 1 from sales_note where note_no like ?").param(series + "%").query(Integer.class).single();
    String noteNo = Notes.number(plantCode, today, kind, seq);
    String irn = null;
    if ("TEST".equals(jdbc.sql("select value ->> 'mode' from tenant_setting where key = 'compliance'").query(String.class).optional().orElse("MANUAL"))) {
      String gstin = jdbc.sql("select gstin from tenant where id = current_tenant()").query(String.class).optional().orElse(null);
      if (gstin != null) irn = Dispatching.irn(gstin, "20" + fy.substring(0, 2) + "-" + fy.substring(3), "CREDIT".equals(kind) ? "CRN" : "DBN", noteNo);
    }
    jdbc.sql("update sales_note set status = 'ISSUED', note_no = ?, note_date = ?, irn = ?, decided_by = ?, decided_at = now() where id = ?")
        .params(noteNo, Date.valueOf(today), irn, who.getName(), noteId).update();

    if ("RETURN".equals(code))
      for (Map<String, Object> x : jdbc.sql("""
          select nl.item, nl.qty_mt, l.lot_no from sales_note_line nl join dispatch_line dl on dl.tenant_id = nl.tenant_id and dl.id = nl.dispatch_line_id
          left join production_lot l on l.id = dl.lot_id where nl.note_id = ?""").param(noteId).query().listOfRows())
        jdbc.sql("insert into stock_ledger(tenant_id, plant_id, location, item, lot_ref, movement, qty_mt, reference) values (current_tenant(), ?, ?, ?, ?, 'RECEIPT', ?, ?)")
            .params(d.get("plant_id"), n.get("return_location"), x.get("item"), x.get("lot_no"), x.get("qty_mt"), "Credit note " + noteNo).update();

    UUID customer = (UUID) d.get("customer_id");
    if ("CREDIT".equals(kind)) settleWithCredit(noteId, dispatchId, customer, (BigDecimal) n.get("total"));
    else AccountsService.applyOnAccount(jdbc, customer);
    audit.record(who.getName(), "sales.note.issue", noteNo, "REQUESTED", "ISSUED · " + d.get("invoice_no") + " · ₹" + ((BigDecimal) n.get("total")).toPlainString(), (String) n.get("reason"));
    return Map.of("id", noteId, "status", "ISSUED", "noteNo", noteNo);
  }

  /** A credit note settles its own invoice first, then the customer's other open invoices oldest first; the rest is the customer's credit. */
  void settleWithCredit(UUID noteId, UUID dispatchId, UUID customer, BigDecimal amount) {
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('on_account:' || ?::text, 0))").param(customer).query().singleRow();
    List<Map<String, Object>> open = new ArrayList<>(jdbc.sql("""
        select dispatch_id, invoice_no, total - settled as due from invoice_balance where customer_id = ? and total - settled > 0
        order by (dispatch_id = ?) desc, invoice_date, invoice_no""").params(customer, dispatchId).query().listOfRows());
    Map<String, UUID> byNo = new LinkedHashMap<>();
    List<Allocation.Open> docs = new ArrayList<>();
    for (Map<String, Object> o : open) { byNo.put((String) o.get("invoice_no"), (UUID) o.get("dispatch_id")); docs.add(new Allocation.Open((String) o.get("invoice_no"), (BigDecimal) o.get("due"))); }
    if (docs.isEmpty()) return;
    for (Allocation.Applied ap : Allocation.oldestFirst(amount, docs).applied())
      jdbc.sql("insert into credit_note_allocation(tenant_id, note_id, dispatch_id, amount) values (current_tenant(), ?, ?, ?)").params(noteId, byNo.get(ap.ref()), ap.amount()).update();
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> notes(UUID plantId) {
    return jdbc.sql("""
        select n.id, n.kind, n.reason_code as "reasonCode", n.reason, n.status, n.note_no as "noteNo", n.note_date as "noteDate", d.invoice_no as "invoiceNo", p.name as customer,
               n.taxable, n.total, n.return_location as "returnLocation", n.requested_by as "requestedBy", n.decided_by as "decidedBy", n.decision_reason as "decisionReason", n.irn,
               coalesce((select sum(a.amount) from credit_note_allocation a where a.note_id = n.id), 0) as applied
        from sales_note n join dispatch d on d.id = n.dispatch_id join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id
        where n.plant_id = ? order by (n.status = 'REQUESTED') desc, n.requested_at desc limit 200""").param(plantId).query().listOfRows();
  }
}
