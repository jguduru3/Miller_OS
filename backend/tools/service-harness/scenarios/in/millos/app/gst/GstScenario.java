package in.millos.app.gst;

import static in.millos.app.Harness.*;

import in.millos.app.audit.AuditService;
import in.millos.app.gst.GstReturnsService.FilingRequest;
import in.millos.domain.gst.GstReturnRuleViolation;
import in.millos.domain.gst.GstReturns.Report;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** GST returns through the real GstReturnsService, on the invoices the sales and reports scenarios raised this month. */
public final class GstScenario {
  static final Auth ACCT = new Auth("lakshmi", "ACCOUNTANT");

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## GST returns (real GstReturnsService)");
    JdbcClient jdbc = new JdbcClient();
    GstReturnsService g = new GstReturnsService(jdbc, new AuditService(jdbc), Clock.systemUTC());
    YearMonth month = YearMonth.now(ZoneId.of("Asia/Kolkata"));
    String state = tx(() -> jdbc.sql("select state_code from tenant where id = current_tenant()").query(String.class).single());
    owner("update tenant set gstin = null where id = '" + tenant + "'");
    refused("returns need the mill's GSTIN", GstReturnRuleViolation.class, "GSTIN", () -> g.view(month.toString()));
    owner("update tenant set gstin = '" + state + "AABCV1234F1Z7' where id = '" + tenant + "'");

    Report r = (Report) tx(() -> g.view(month.toString())).get("report");
    // The books: invoices of the month, less credit notes and plus debit notes issued in it.
    Map<String, Object> books = tx(() -> jdbc.sql("""
        select (select count(*) from dispatch where invoice_date between ?1 and ?2) as n,
               (select coalesce(sum(taxable), 0) from dispatch where invoice_date between ?1 and ?2)
             + (select coalesce(sum(case kind when 'DEBIT' then taxable else -taxable end), 0) from sales_note where status = 'ISSUED' and note_date between ?1 and ?2) as taxable,
               (select coalesce(sum(cgst + sgst + igst), 0) from dispatch where invoice_date between ?1 and ?2)
             + (select coalesce(sum(case kind when 'DEBIT' then cgst + sgst + igst else -(cgst + sgst + igst) end), 0) from sales_note where status = 'ISSUED' and note_date between ?1 and ?2) as tax"""
        .replace("?1", "cast(? as date)").replace("?2", "cast(? as date)"))
        .params(month.atDay(1).toString(), month.atEndOfMonth().toString(), month.atDay(1).toString(), month.atEndOfMonth().toString(),
            month.atDay(1).toString(), month.atEndOfMonth().toString(), month.atDay(1).toString(), month.atEndOfMonth().toString(),
            month.atDay(1).toString(), month.atEndOfMonth().toString()).query().singleRow());
    BigDecimal tax = r.gstr3b().igst().add(r.gstr3b().cgst()).add(r.gstr3b().sgst());
    ok("returns agree with the books: " + books.get("n") + " invoices with the month's notes, taxable ₹" + books.get("taxable") + " (taxed + exempt), tax ₹" + books.get("tax"),
        r.invoices() == ((Number) books.get("n")).intValue() && r.gstr3b().taxable().add(r.gstr3b().exempt()).compareTo((BigDecimal) books.get("taxable")) == 0
            && tax.compareTo((BigDecimal) books.get("tax")) == 0);
    long registered = tx(() -> jdbc.sql("""
        select count(*) from dispatch d join sales_order o on o.id = d.order_id join party p on p.id = o.customer_id
        where p.gstin is not null and d.invoice_date between ? and ? and d.igst + d.cgst + d.sgst > 0""")
        .params(java.sql.Date.valueOf(month.atDay(1)), java.sql.Date.valueOf(month.atEndOfMonth())).query(Long.class).single());
    ok("every taxed invoice to a registered buyer is in B2B (" + registered + ")", r.b2b().size() == registered);
    ok("HSN summary covers the same taxable value", r.hsn().stream().map(h -> h.taxable()).reduce(BigDecimal.ZERO, BigDecimal::add)
        .compareTo(r.gstr3b().taxable().add(r.gstr3b().exempt())) == 0);

    Map<String, Object> json = tx(() -> g.portalJson(month.toString()));
    ok("offline-tool JSON: period " + json.get("fp") + ", b2b for each buyer GSTIN, HSN split B2B/B2C", json.get("fp").equals(String.format("%02d%d", month.getMonthValue(), month.getYear()))
        && ((List<?>) json.get("b2b")).size() == r.b2b().stream().map(i -> i.customerGstin()).distinct().count() && ((Map<String, Object>) json.get("hsn")).containsKey("hsn_b2c"));

    refused("this month cannot be filed before it ends", GstReturnRuleViolation.class, "after its month ends", () -> g.recordFiling(new FilingRequest(month.toString(), "GSTR1", "AA3611260123456", null), ACCT));
    // A month long past that no scenario writes invoices to: "last month" changes with the date the suite runs and can hold
    // other scenarios' fixtures, which made this depend on the calendar.
    YearMonth last = month.minusMonths(30);
    refused("an ARN is 15 letters and digits", GstReturnRuleViolation.class, "ARN", () -> g.recordFiling(new FilingRequest(last.toString(), "GSTR1", "12345", null), ACCT));
    tx(() -> g.recordFiling(new FilingRequest(last.toString(), "gstr1", "aa3610260123456", LocalDate.now(ZoneId.of("Asia/Kolkata"))), ACCT));
    ok("a past month's GSTR-1 recorded with its ARN", tx(() -> g.view(last.toString())).get("filings").toString().contains("AA3610260123456"));
    refused("a return is recorded once", GstReturnRuleViolation.class, "already recorded", () -> g.recordFiling(new FilingRequest(last.toString(), "GSTR1", "AA3610260999999", null), ACCT));
    ok("audit chain intact after GST", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
