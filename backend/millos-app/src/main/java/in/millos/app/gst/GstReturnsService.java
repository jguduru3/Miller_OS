package in.millos.app.gst;

import in.millos.app.audit.AuditService;
import in.millos.domain.gst.GstReturnRuleViolation;
import in.millos.domain.gst.GstReturns;
import in.millos.domain.gst.GstReturns.*;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
 * GSTR-1 and GSTR-3B (outward supplies) for a month from the mill's tax invoices, the same figures in the GST offline
 * tool's JSON layout, and the record of each return filed (with the portal's ARN), after which the month takes no new
 * invoices. MillOS does not file with the portal; the accountant checks the figures, files, and records the ARN here.
 */
@Service
public class GstReturnsService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  static final DateTimeFormatter PORTAL_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final Clock clock;

  public GstReturnsService(JdbcClient jdbc, AuditService audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

  public record FilingRequest(String period, String returnType, String arn, LocalDate filedOn) {}

  static YearMonth period(String p) {
    try { return YearMonth.parse(p); } catch (RuntimeException e) { throw new GstReturnRuleViolation("Period is a month, for example 2026-11"); }
  }

  @Transactional(readOnly = true)
  public Report report(YearMonth period) {
    Map<String, Object> mill = jdbc.sql("select gstin, state_code from tenant where id = current_tenant()").query().singleRow();
    Map<UUID, Invoice> byId = new LinkedHashMap<>();
    Map<UUID, List<InvoiceLine>> lines = new LinkedHashMap<>();
    jdbc.sql("""
        select d.id, l.item, l.qty_mt, ol.rate_per_qtl, ol.gst_pct from dispatch d join dispatch_line l on l.dispatch_id = d.id
        join sales_order_line ol on ol.tenant_id = l.tenant_id and ol.id = l.order_line_id
        where d.invoice_date between ? and ? order by d.invoice_no, l.id""").params(Date.valueOf(period.atDay(1)), Date.valueOf(period.atEndOfMonth()))
        .query().listOfRows().forEach(r -> lines.computeIfAbsent((UUID) r.get("id"), k -> new ArrayList<>())
            .add(new InvoiceLine((String) r.get("item"), (BigDecimal) r.get("qty_mt"), (BigDecimal) r.get("rate_per_qtl"), (BigDecimal) r.get("gst_pct"))));
    jdbc.sql("""
        select d.id, d.invoice_no, d.invoice_date, p.name, p.gstin, o.place_of_supply, d.taxable, d.cgst, d.sgst, d.igst, d.total
        from dispatch d join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id
        where d.invoice_date between ? and ? order by d.invoice_no""").params(Date.valueOf(period.atDay(1)), Date.valueOf(period.atEndOfMonth()))
        .query().listOfRows().forEach(r -> byId.put((UUID) r.get("id"), new Invoice((String) r.get("invoice_no"), ((Date) r.get("invoice_date")).toLocalDate(),
            (String) r.get("name"), (String) r.get("gstin"), (String) r.get("place_of_supply"), (BigDecimal) r.get("taxable"), (BigDecimal) r.get("cgst"),
            (BigDecimal) r.get("sgst"), (BigDecimal) r.get("igst"), (BigDecimal) r.get("total"), lines.getOrDefault((UUID) r.get("id"), List.of()))));
    return GstReturns.build(period, (String) mill.get("gstin"), (String) mill.get("state_code"), new ArrayList<>(byId.values()));
  }

  @Transactional(readOnly = true)
  public Map<String, Object> view(String p) {
    YearMonth period = period(p);
    Report r = report(period);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("report", r);
    out.put("filings", jdbc.sql("""
        select return_type as "returnType", arn, filed_on as "filedOn", filed_by as "filedBy", invoices, taxable, tax from gst_return_filing where period = ? order by return_type""")
        .param(period.toString()).query().listOfRows());
    return out;
  }

  /** GSTR-1 in the GST offline tool's JSON layout (b2b, b2cl, b2cs, nil, hsn, doc_issue). Import it into the offline tool and check before uploading. */
  @Transactional(readOnly = true)
  public Map<String, Object> portalJson(String p) {
    Report r = report(period(p));
    Map<String, Object> j = new LinkedHashMap<>();
    j.put("gstin", r.gstin());
    j.put("fp", GstReturns.portalPeriod(r.period()));
    Map<String, List<Map<String, Object>>> byCtin = new LinkedHashMap<>();
    for (InvoiceRows i : r.b2b()) byCtin.computeIfAbsent(i.customerGstin(), k -> new ArrayList<>()).add(inv(i, true));
    List<Map<String, Object>> b2b = new ArrayList<>();
    byCtin.forEach((ctin, invs) -> b2b.add(Map.of("ctin", ctin, "inv", invs)));
    j.put("b2b", b2b);
    Map<String, List<Map<String, Object>>> byPos = new LinkedHashMap<>();
    for (InvoiceRows i : r.b2cl()) byPos.computeIfAbsent(i.placeOfSupply(), k -> new ArrayList<>()).add(inv(i, false));
    List<Map<String, Object>> b2cl = new ArrayList<>();
    byPos.forEach((pos, invs) -> b2cl.add(Map.of("pos", pos, "inv", invs)));
    j.put("b2cl", b2cl);
    j.put("b2cs", r.b2cs().stream().map(c -> { Map<String, Object> m = new LinkedHashMap<>();
      m.put("sply_ty", c.supplyType()); m.put("pos", c.placeOfSupply()); m.put("typ", "OE"); m.put("rt", c.rate()); m.put("txval", c.taxable());
      m.put("iamt", c.igst()); m.put("camt", c.cgst()); m.put("samt", c.sgst()); m.put("csamt", BigDecimal.ZERO); return m; }).toList());
    j.put("nil", Map.of("inv", r.exempt().stream().map(e -> Map.of("sply_ty", e.supplyType(), "expt_amt", e.value(), "nil_amt", BigDecimal.ZERO, "ngsup_amt", BigDecimal.ZERO)).toList()));
    List<Map<String, Object>> hsnB2b = new ArrayList<>(), hsnB2c = new ArrayList<>();
    int n = 0;
    for (Hsn h : r.hsn()) { Map<String, Object> m = new LinkedHashMap<>();
      m.put("num", ++n); m.put("hsn_sc", h.hsn()); m.put("desc", h.description()); m.put("uqc", "MTS"); m.put("qty", h.qtyMt()); m.put("rt", h.rate());
      m.put("txval", h.taxable()); m.put("iamt", h.igst()); m.put("camt", h.cgst()); m.put("samt", h.sgst()); m.put("csamt", BigDecimal.ZERO);
      (h.b2b() ? hsnB2b : hsnB2c).add(m); }
    j.put("hsn", Map.of("hsn_b2b", hsnB2b, "hsn_b2c", hsnB2c));
    List<Map<String, Object>> docs = new ArrayList<>();
    int k = 0;
    for (DocSeries d : r.documents()) docs.add(Map.of("num", ++k, "from", d.from(), "to", d.to(), "totnum", d.issued() + d.missingNumbers(), "cancel", d.missingNumbers(), "net_issue", d.issued()));
    j.put("doc_issue", Map.of("doc_det", List.of(Map.of("doc_num", 1, "docs", docs))));
    return j;
  }

  private static Map<String, Object> inv(InvoiceRows i, boolean b2b) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("inum", i.invoiceNo()); m.put("idt", i.date().format(PORTAL_DATE)); m.put("val", i.value()); m.put("pos", i.placeOfSupply());
    if (b2b) { m.put("rchrg", "N"); m.put("inv_typ", "R"); }
    List<Map<String, Object>> itms = new ArrayList<>();
    int n = 0;
    for (RateRow r : i.rows()) {
      Map<String, Object> det = new LinkedHashMap<>();
      det.put("rt", r.rate()); det.put("txval", r.taxable()); det.put("iamt", r.igst());
      if (b2b) { det.put("camt", r.cgst()); det.put("samt", r.sgst()); }
      det.put("csamt", BigDecimal.ZERO);
      itms.add(Map.of("num", ++n, "itm_det", det));
    }
    m.put("itms", itms);
    return m;
  }

  /** Record a return filed on the portal. GSTR-1 is refused while the month's report has errors; a filed GSTR-1 closes the month to new invoices. */
  @Transactional
  public Map<String, Object> recordFiling(FilingRequest f, Authentication who) {
    YearMonth period = period(f.period());
    String type = f.returnType() == null ? null : f.returnType().trim().toUpperCase();
    LocalDate today = LocalDate.now(clock.withZone(INDIA));
    GstReturns.requireFiling(type, period, f.arn(), today);
    LocalDate filedOn = f.filedOn() == null ? today : f.filedOn();
    if (filedOn.isAfter(today) || !filedOn.isAfter(period.atEndOfMonth())) throw new GstReturnRuleViolation("The filing date is after the month ends and not in the future");
    if (jdbc.sql("select count(*) from gst_return_filing where period = ? and return_type = ?").params(period.toString(), type).query(Long.class).single() > 0)
      throw new GstReturnRuleViolation(type + " for " + period + " is already recorded as filed");
    Report r = report(period);
    long errors = r.checks().stream().filter(c -> "ERROR".equals(c.level())).count();
    if ("GSTR1".equals(type) && errors > 0) throw new GstReturnRuleViolation(errors + (errors == 1 ? " error needs" : " errors need") + " correcting before GSTR-1 for " + period + " is filed");
    BigDecimal tax = r.gstr3b().igst().add(r.gstr3b().cgst()).add(r.gstr3b().sgst());
    jdbc.sql("insert into gst_return_filing(tenant_id, period, return_type, arn, filed_on, filed_by, invoices, taxable, tax) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)")
        .params(period.toString(), type, f.arn().trim().toUpperCase(), Date.valueOf(filedOn), who.getName(), r.invoices(), r.gstr3b().taxable(), tax).update();
    audit.record(who.getName(), "gst.filed", type + " " + period, null, f.arn().trim().toUpperCase() + " · taxable ₹" + r.gstr3b().taxable().toPlainString(), null);
    return Map.of("period", period.toString(), "returnType", type, "arn", f.arn().trim().toUpperCase());
  }
}
