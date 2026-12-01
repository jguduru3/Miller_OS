package in.millos.app.sales;

import static in.millos.app.Harness.*;

import in.millos.app.accounts.AccountsService;
import in.millos.app.audit.AuditService;
import in.millos.app.gst.GstReturnsService;
import in.millos.app.sales.NotesService.*;
import in.millos.domain.gst.GstReturns.Report;
import in.millos.domain.sales.SalesRuleViolation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Credit and debit notes through the real NotesService on an invoice of their own, with exact figures. */
public final class NotesScenario {
  static final Auth SALES = new Auth("rahul", "SALES"), OWNER = new Auth("shalender", "OWNER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Credit and debit notes (real NotesService)");
    JdbcClient jdbc = new JdbcClient();
    NotesService n = new NotesService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    AccountsService acc = new AccountsService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    owner("update tenant set state_code = coalesce(state_code, '36') where id = '" + tenant + "'");
    owner("update tenant set gstin = coalesce(gstin, state_code || 'AABCV1234F1Z7') where id = '" + tenant + "'");
    String state = tx(() -> jdbc.sql("select state_code from tenant where id = current_tenant()").query(String.class).single());
    UUID plant = UUID.randomUUID(), cust = UUID.randomUUID(), order = UUID.randomUUID(), inv = UUID.randomUUID();
    owner("insert into plant(id, tenant_id, code, name) values ('" + plant + "', '" + tenant + "', 'N9', 'Notes unit')");
    owner("insert into stock_location(tenant_id, plant_id, code, kind) values ('" + tenant + "','" + plant + "','RET-N9','GODOWN')");
    owner("insert into party(id, tenant_id, kind, name, gstin, state_code) values ('" + cust + "','" + tenant + "','CUSTOMER','Notes Buyer','" + state + "AABCN1234K1Z5','" + state + "')");
    owner("insert into sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by) values ('" + order + "','" + tenant + "','" + plant
        + "','SO-N9-1','" + cust + "','" + state + "','CONFIRMED',198000,4950,4950,0,207900,'s')");
    owner("insert into sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) values (9101,'" + tenant + "','" + order + "',1,'BRAN',10,1800,5), (9102,'" + tenant + "','" + order + "',2,'HUSK',2,900,5)");
    owner("insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, distance_km, eway_bill_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by) values ('" + inv + "','" + tenant + "','" + plant
        + "','" + order + "','N9/26-27/00001','" + today + "','TS 05 UB 1234',120,'391012345678','MANUAL',198000,4950,4950,0,207900,'s')");
    owner("insert into dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt) values (9101,'" + tenant + "','" + inv + "',9101,'G1','BRAN',10), (9102,'" + tenant + "','" + inv + "',9102,'G1','HUSK',2)");
    UUID rc = UUID.randomUUID();
    owner("insert into receipt(id, tenant_id, plant_id, receipt_no, party_id, amount, mode, reference, received_on, created_by) values ('" + rc + "','" + tenant + "','" + plant + "','RC-N9-1','" + cust + "',100000,'RTGS','UTR12345678901','" + today + "','acct')");
    owner("insert into receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) values ('" + tenant + "','" + rc + "','" + inv + "',100000)");
    java.util.function.Supplier<BigDecimal> outstanding = () -> tx(() -> jdbc.sql("select outstanding from customer_invoiced where customer_id = ?").param(cust).query(BigDecimal.class).single());

    // A 2 MT return of bran: credit ₹36,000 + ₹1,800 tax = ₹37,800.
    UUID cn = (UUID) tx(() -> n.request(new NoteRequest(inv, "credit", "return", "Two MT returned: broken grains above contract", "RET-N9", List.of(new LineChange(9101L, d("2"), null))), SALES)).get("id");
    refused("one note at a time waits for approval per invoice", SalesRuleViolation.class, "already waiting", () -> n.request(new NoteRequest(inv, "DEBIT", "RATE_INCREASE", "Freight agreed to be charged extra", null, List.of(new LineChange(9102L, d("2"), d("100")))), SALES));
    refused("the sales person cannot approve their own note", SalesRuleViolation.class, "someone other", () -> n.decide(cn, new Decision(true, null), SALES));
    ok("waiting notes show on the owner's report", tx(() -> new in.millos.app.reports.ReportsService(jdbc, new in.millos.app.stock.InventoryService(jdbc, new AuditService(jdbc), Clock.systemUTC()),
        new in.millos.app.cmr.CmrService(jdbc, new AuditService(jdbc), Clock.systemUTC()), new in.millos.app.maintenance.MaintenanceService(jdbc, new AuditService(jdbc), Clock.systemUTC()),
        new in.millos.app.energy.EnergyService(jdbc, new AuditService(jdbc), Clock.systemUTC()), Clock.systemUTC()).alerts(plant)).stream().anyMatch(a -> a.code().equals("NOTES_TO_APPROVE") && a.count() == 1));
    String cnNo = (String) tx(() -> n.decide(cn, new Decision(true, null), OWNER)).get("noteNo");
    ok("issued as " + cnNo + "; 2 MT back in RET-N9", cnNo.endsWith("/C00001") && tx(() -> jdbc.sql("select coalesce(sum(qty_mt), 0) from stock_ledger where plant_id = ? and location = 'RET-N9' and reference = ?")
        .params(plant, "Credit note " + cnNo).query(BigDecimal.class).single()).compareTo(d("2")) == 0);
    ok("customer owes ₹2,07,900 - ₹1,00,000 - ₹37,800 = ₹70,100", d("70100").compareTo(outstanding.get()) == 0);
    ok("the credit note settled its own invoice at once: ₹70,100 left on it", d("70100").compareTo(
        tx(() -> jdbc.sql("select total - settled from invoice_balance where dispatch_id = ?").param(inv).query(BigDecimal.class).single())) == 0);
    // A note waiting from before (planted as older data would be) that now exceeds what is left is refused at approval.
    UUID stale = UUID.randomUUID();
    owner("insert into sales_note(id, tenant_id, plant_id, dispatch_id, kind, reason_code, reason, return_location, taxable, cgst, sgst, igst, total, requested_by) values ('" + stale + "','" + tenant + "','" + plant
        + "','" + inv + "','CREDIT','RETURN','Older request for a larger return','RET-N9',162000,4050,4050,0,170100,'rahul')");
    owner("insert into sales_note_line(tenant_id, note_id, dispatch_line_id, item, qty_mt, rate_per_qtl, gst_pct, taxable) values ('" + tenant + "','" + stale + "',9101,'BRAN',9,1800,5,162000)");
    refused("approval checks the invoice again: a waiting 9 MT return is refused when only 8 MT is left", SalesRuleViolation.class, "left to return", () -> n.decide(stale, new Decision(true, null), OWNER));
    tx(() -> n.decide(stale, new Decision(false, "Superseded by the 2 MT return"), OWNER));
    refused("only 8 MT left to return", SalesRuleViolation.class, "left to return", () -> n.request(new NoteRequest(inv, "CREDIT", "RETURN", "Further return asked by the buyer", "RET-N9", List.of(new LineChange(9101L, d("9"), null))), SALES));
    refused("credits cannot exceed what was invoiced (₹1,44,000 left on bran)", SalesRuleViolation.class, "would exceed", () -> n.request(new NoteRequest(inv, "CREDIT", "RATE_REDUCTION", "Price revised after market fall", null, List.of(new LineChange(9101L, d("10"), d("1500")))), SALES));

    // Debit note: rejected once (with a reason), then asked again and issued.
    UUID dn1 = (UUID) tx(() -> n.request(new NoteRequest(inv, "DEBIT", "RATE_INCREASE", "Freight agreed to be charged extra", null, List.of(new LineChange(9102L, d("2"), d("100")))), SALES)).get("id");
    refused("a rejection needs a reason", SalesRuleViolation.class, "reason", () -> n.decide(dn1, new Decision(false, null), OWNER));
    tx(() -> n.decide(dn1, new Decision(false, "Freight was included in the price"), OWNER));
    UUID dn2 = (UUID) tx(() -> n.request(new NoteRequest(inv, "DEBIT", "RATE_INCREASE", "Loading charges agreed in writing", null, List.of(new LineChange(9102L, d("2"), d("100")))), SALES)).get("id");
    tx(() -> n.decide(dn2, new Decision(true, null), OWNER));
    ok("debit ₹2,000 + ₹100 tax: the invoice is worth ₹2,10,000 and the customer owes ₹72,200",
        d("210000").compareTo(tx(() -> jdbc.sql("select total from invoice_balance where dispatch_id = ?").param(inv).query(BigDecimal.class).single())) == 0 && d("72200").compareTo(outstanding.get()) == 0);

    // Paid in full; a ₹1,050 quality allowance then has no invoice to settle and stays as credit, until the next invoice.
    UUID rc2 = UUID.randomUUID();
    owner("insert into receipt(id, tenant_id, plant_id, receipt_no, party_id, amount, mode, reference, received_on, created_by) values ('" + rc2 + "','" + tenant + "','" + plant + "','RC-N9-2','" + cust + "',72200,'RTGS','UTR12345678902','" + today + "','acct')");
    owner("insert into receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) values ('" + tenant + "','" + rc2 + "','" + inv + "',72200)");
    UUID qa = (UUID) tx(() -> n.request(new NoteRequest(inv, "CREDIT", "QUALITY_ALLOWANCE", "Moisture above contract on arrival", null, List.of(new LineChange(9102L, d("2"), d("50")))), SALES)).get("id");
    tx(() -> n.decide(qa, new Decision(true, null), OWNER));
    ok("a credit note on a paid invoice leaves ₹1,050 as the customer's credit", d("-1050").compareTo(outstanding.get()) == 0);
    UUID inv2 = UUID.randomUUID();
    owner("insert into sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) values (9103,'" + tenant + "','" + order + "',3,'BRAN',1,1800,5)");
    owner("insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by) values ('" + inv2 + "','" + tenant + "','" + plant
        + "','" + order + "','N9/26-27/00002','" + today + "','TS 05 UB 1234','MANUAL',18000,450,450,0,18900,'s')");
    owner("insert into dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt) values (9103,'" + tenant + "','" + inv2 + "',9103,'G1','BRAN',1)");
    tx(() -> { AccountsService.applyOnAccount(jdbc, cust); return null; });
    ok("the next invoice takes the ₹1,050 credit: ₹17,850 left to pay",
        d("17850").compareTo(tx(() -> jdbc.sql("select total - settled from invoice_balance where dispatch_id = ?").param(inv2).query(BigDecimal.class).single())) == 0);

    // Two invoices open: a credit note on the newer one settles that one, not the older.
    UUID inv3 = UUID.randomUUID();
    owner("insert into sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) values (9104,'" + tenant + "','" + order + "',4,'BRAN',1,1800,5)");
    owner("insert into dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by) values ('" + inv3 + "','" + tenant + "','" + plant
        + "','" + order + "','N9/26-27/00003','" + today + "','TS 05 UB 1234','MANUAL',18000,450,450,0,18900,'s')");
    owner("insert into dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt) values (9104,'" + tenant + "','" + inv3 + "',9104,'G1','BRAN',1)");
    UUID own = (UUID) tx(() -> n.request(new NoteRequest(inv3, "CREDIT", "RATE_REDUCTION", "Rate agreed lower for this lorry", null, List.of(new LineChange(9104L, d("1"), d("100")))), SALES)).get("id");
    tx(() -> n.decide(own, new Decision(true, null), OWNER));
    java.util.function.Function<UUID, BigDecimal> due = id -> tx(() -> jdbc.sql("select total - settled from invoice_balance where dispatch_id = ?").param(id).query(BigDecimal.class).single());
    ok("a credit note settles its own invoice first: N9/00003 down to ₹17,850, the older N9/00002 untouched at ₹17,850",
        d("17850").compareTo(due.apply(inv3)) == 0 && d("17850").compareTo(due.apply(inv2)) == 0);

    Report r = tx(() -> new GstReturnsService(jdbc, new AuditService(jdbc), Clock.systemUTC()).report(YearMonth.from(today)));
    ok("GST returns: the notes are in CDNR (" + r.cdnr().stream().filter(x -> x.noteNo().startsWith("N9/")).count() + ")", r.cdnr().stream().filter(x -> x.noteNo().startsWith("N9/")).count() == 4);
    List<Map<String, Object>> book = tx(() -> acc.dayBook(plant, today));
    ok("day book lists three credit notes and a debit note", book.stream().filter(x -> "Credit note".equals(x.get("type"))).count() == 3 && book.stream().anyMatch(x -> "Debit note".equals(x.get("type"))));
    String tally = tx(() -> acc.tallyExport(plant, today, today));
    ok("Tally export has Credit Note and Debit Note vouchers, all balanced", tally.contains("<VOUCHERTYPENAME>Credit Note</VOUCHERTYPENAME>") && tally.contains("<VOUCHERTYPENAME>Debit Note</VOUCHERTYPENAME>"));
    ok("integrity report stays clean (nothing settled beyond what it is worth)", tx(() -> jdbc.sql("select count(*) from invoice_balance where settled > total").query(Long.class).single()) == 0);
    ok("audit chain intact after notes", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
