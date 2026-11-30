package in.millos.domain.gst;

import in.millos.domain.sales.Gst;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GSTR-1 and GSTR-3B (outward supplies) from the mill's tax invoices for a month, computed with the same rules the
 * invoices used (Gst: tax per line, rounded to paise). Sections: B2B (registered buyers, by invoice and rate), B2CL
 * (inter-state to unregistered above the limit, by invoice), B2CS (other unregistered, by place of supply and rate),
 * exempt supplies (rate 0), HSN summary (B2B and B2C apart), documents issued; and the 3B outward summary. Input tax
 * credit is not tracked by MillOS, so 3B table 4 is left to the accountant. Every figure should be checked against the
 * GST portal before filing; the checks below list what to look at.
 */
public final class GstReturns {
  private GstReturns() {}

  /** Inter-state invoices to unregistered buyers above this value go to B2CL (₹1,00,000 for invoices from August 2024). */
  public static final BigDecimal B2CL_LIMIT = new BigDecimal("100000");
  static final BigDecimal TEN = BigDecimal.TEN, TOLERANCE = new BigDecimal("0.05");
  static final Pattern GSTIN = Pattern.compile("^(\\d{2})[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
  static final Pattern SERIES = Pattern.compile("^(.*?)(\\d+)$");

  public record InvoiceLine(String item, BigDecimal qtyMt, BigDecimal ratePerQtl, BigDecimal gstPct) {}
  public record Invoice(String invoiceNo, LocalDate date, String customerName, String customerGstin, String placeOfSupply,
                        BigDecimal taxable, BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal total, List<InvoiceLine> lines) {}

  public record RateRow(BigDecimal rate, BigDecimal taxable, BigDecimal igst, BigDecimal cgst, BigDecimal sgst) {}
  public record InvoiceRows(String invoiceNo, LocalDate date, String customerName, String customerGstin, String placeOfSupply, BigDecimal value, List<RateRow> rows) {}
  public record B2cs(String supplyType, String placeOfSupply, BigDecimal rate, BigDecimal taxable, BigDecimal igst, BigDecimal cgst, BigDecimal sgst) {}
  public record Exempt(String supplyType, BigDecimal value) {}
  public record Hsn(boolean b2b, String hsn, String description, BigDecimal rate, BigDecimal qtyMt, BigDecimal value, BigDecimal taxable, BigDecimal igst, BigDecimal cgst, BigDecimal sgst) {}
  public record DocSeries(String kind, String prefix, String from, String to, int issued, int missingNumbers) {}
  /** A credit (C) or debit (D) note issued in the month, against its original invoice. */
  public record Note(String noteNo, String kind, LocalDate date, String customerName, String customerGstin, String placeOfSupply,
                     String originalInvoiceNo, LocalDate originalDate, BigDecimal originalValue, boolean returnsGoods, BigDecimal value, List<InvoiceLine> lines) {}
  public record NoteRows(String noteNo, String kind, LocalDate date, String customerName, String customerGstin, String placeOfSupply,
                         String originalInvoiceNo, LocalDate originalDate, BigDecimal value, List<RateRow> rows) {}
  public record Summary3b(BigDecimal taxable, BigDecimal igst, BigDecimal cgst, BigDecimal sgst, BigDecimal exempt, Map<String, BigDecimal[]> interStateUnregisteredByState) {}
  public record Check(String level, String invoiceNo, String message) {}
  public record Report(YearMonth period, String gstin, List<InvoiceRows> b2b, List<InvoiceRows> b2cl, List<B2cs> b2cs, List<Exempt> exempt, List<Hsn> hsn,
                       List<DocSeries> documents, Summary3b gstr3b, List<Check> checks, int invoices, List<NoteRows> cdnr, List<NoteRows> cdnur, int notes) {}

  public static String description(String hsn) {
    return switch (hsn) { case "100610" -> "Paddy (rice in the husk)"; case "2302" -> "Rice bran"; case "1213" -> "Rice husk"; default -> "Rice"; };
  }

  public static Report build(YearMonth period, String gstin, String supplierState, List<Invoice> invoices) {
    return build(period, gstin, supplierState, invoices, List.of());
  }

  /**
   * With the month's credit and debit notes: notes to registered buyers go to CDNR; to unregistered buyers on a B2CL
   * invoice, to CDNUR; others are netted into B2CS. All are netted into exempt, HSN (quantity only for goods returned) and 3B.
   */
  public static Report build(YearMonth period, String gstin, String supplierState, List<Invoice> invoices, List<Note> notes) {
    if (gstin == null || !GSTIN.matcher(gstin).matches()) throw new GstReturnRuleViolation("Record the mill's GSTIN before preparing GST returns");
    if (!gstin.substring(0, 2).equals(supplierState)) throw new GstReturnRuleViolation("The mill's GSTIN does not belong to its state (" + supplierState + ")");
    List<InvoiceRows> b2b = new ArrayList<>(), b2cl = new ArrayList<>();
    Map<String, B2cs> b2cs = new TreeMap<>();
    Map<String, BigDecimal> exempt = new TreeMap<>();
    Map<String, Hsn> hsn = new TreeMap<>();
    List<Check> checks = new ArrayList<>();
    BigDecimal tx = BigDecimal.ZERO, ig = BigDecimal.ZERO, cg = BigDecimal.ZERO, sg = BigDecimal.ZERO, ex = BigDecimal.ZERO;
    Map<String, BigDecimal[]> interUnreg = new TreeMap<>();

    for (Invoice inv : invoices) {
      if (!YearMonth.from(inv.date()).equals(period)) throw new GstReturnRuleViolation("Invoice " + inv.invoiceNo() + " is not in " + period);
      boolean inter = !supplierState.equals(inv.placeOfSupply());
      String ctin = inv.customerGstin() == null || inv.customerGstin().isBlank() ? null : inv.customerGstin().trim().toUpperCase();
      boolean registered = ctin != null;
      if (registered && !GSTIN.matcher(ctin).matches()) checks.add(new Check("ERROR", inv.invoiceNo(), "Buyer GSTIN " + ctin + " is not a valid GSTIN"));
      if (registered && GSTIN.matcher(ctin).matches() && !ctin.substring(0, 2).equals(inv.placeOfSupply()))
        checks.add(new Check("WARNING", inv.invoiceNo(), "Place of supply " + inv.placeOfSupply() + " differs from the buyer's GSTIN state " + ctin.substring(0, 2) + " (correct only if goods were delivered there)"));

      Map<BigDecimal, BigDecimal[]> byRate = new TreeMap<>();
      for (InvoiceLine l : inv.lines()) {
        Gst.Totals t = Gst.of(List.of(new Gst.Line(l.item(), l.qtyMt(), l.ratePerQtl(), l.gstPct())), supplierState, inv.placeOfSupply());
        BigDecimal[] a = byRate.computeIfAbsent(l.gstPct().stripTrailingZeros(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        a[0] = a[0].add(t.taxable()); a[1] = a[1].add(t.igst()); a[2] = a[2].add(t.cgst()); a[3] = a[3].add(t.sgst());
        String code = Gst.hsnFor(l.item());
        String hk = (registered ? "B2B" : "B2C") + "|" + code + "|" + l.gstPct().stripTrailingZeros().toPlainString();
        Hsn h = hsn.get(hk);
        BigDecimal value = t.taxable().add(t.igst()).add(t.cgst()).add(t.sgst());
        hsn.put(hk, h == null ? new Hsn(registered, code, description(code), l.gstPct().stripTrailingZeros(), l.qtyMt(), value, t.taxable(), t.igst(), t.cgst(), t.sgst())
            : new Hsn(registered, code, h.description(), h.rate(), h.qtyMt().add(l.qtyMt()), h.value().add(value), h.taxable().add(t.taxable()), h.igst().add(t.igst()), h.cgst().add(t.cgst()), h.sgst().add(t.sgst())));
      }
      BigDecimal st = BigDecimal.ZERO, si = BigDecimal.ZERO, sc = BigDecimal.ZERO, ss = BigDecimal.ZERO;
      for (BigDecimal[] a : byRate.values()) { st = st.add(a[0]); si = si.add(a[1]); sc = sc.add(a[2]); ss = ss.add(a[3]); }
      if (st.subtract(inv.taxable()).abs().compareTo(TOLERANCE) > 0 || si.subtract(inv.igst()).abs().compareTo(TOLERANCE) > 0
          || sc.subtract(inv.cgst()).abs().compareTo(TOLERANCE) > 0 || ss.subtract(inv.sgst()).abs().compareTo(TOLERANCE) > 0)
        checks.add(new Check("ERROR", inv.invoiceNo(), "Invoice totals differ from its lines (taxable " + inv.taxable().toPlainString() + " vs " + st.toPlainString() + "); check before filing"));

      List<RateRow> taxed = new ArrayList<>();
      for (Map.Entry<BigDecimal, BigDecimal[]> e : byRate.entrySet()) {
        BigDecimal[] a = e.getValue();
        if (e.getKey().signum() == 0) {
          exempt.merge((inter ? "INTER" : "INTRA") + (registered ? "B2B" : "B2C"), a[0], BigDecimal::add);
          ex = ex.add(a[0]);
          continue;
        }
        taxed.add(new RateRow(e.getKey(), a[0], a[1], a[2], a[3]));
        tx = tx.add(a[0]); ig = ig.add(a[1]); cg = cg.add(a[2]); sg = sg.add(a[3]);
        if (!registered && inter) {
          BigDecimal[] u = interUnreg.computeIfAbsent(inv.placeOfSupply(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
          u[0] = u[0].add(a[0]); u[1] = u[1].add(a[1]);
        }
      }
      if (taxed.isEmpty()) continue;
      InvoiceRows rows = new InvoiceRows(inv.invoiceNo(), inv.date(), inv.customerName(), ctin, inv.placeOfSupply(), inv.total(), taxed);
      if (registered) b2b.add(rows);
      else if (inter && inv.total().compareTo(B2CL_LIMIT) > 0) b2cl.add(rows);
      else for (RateRow r : taxed) {
        String key = (inter ? "INTER" : "INTRA") + "|" + inv.placeOfSupply() + "|" + r.rate().toPlainString();
        B2cs c = b2cs.get(key);
        b2cs.put(key, c == null ? new B2cs(inter ? "INTER" : "INTRA", inv.placeOfSupply(), r.rate(), r.taxable(), r.igst(), r.cgst(), r.sgst())
            : new B2cs(c.supplyType(), c.placeOfSupply(), c.rate(), c.taxable().add(r.taxable()), c.igst().add(r.igst()), c.cgst().add(r.cgst()), c.sgst().add(r.sgst())));
      }
    }

    List<NoteRows> cdnr = new ArrayList<>(), cdnur = new ArrayList<>();
    for (Note n : notes) {
      if (!YearMonth.from(n.date()).equals(period)) throw new GstReturnRuleViolation("Note " + n.noteNo() + " is not in " + period);
      BigDecimal sign = "C".equals(n.kind()) ? BigDecimal.ONE.negate() : BigDecimal.ONE;
      boolean inter = !supplierState.equals(n.placeOfSupply());
      String ctin = n.customerGstin() == null || n.customerGstin().isBlank() ? null : n.customerGstin().trim().toUpperCase();
      boolean registered = ctin != null;
      Map<BigDecimal, BigDecimal[]> byRate = new TreeMap<>();
      for (InvoiceLine l : n.lines()) {
        Gst.Totals t = Gst.of(List.of(new Gst.Line(l.item(), l.qtyMt(), l.ratePerQtl(), l.gstPct())), supplierState, n.placeOfSupply());
        BigDecimal[] a = byRate.computeIfAbsent(l.gstPct().stripTrailingZeros(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        a[0] = a[0].add(t.taxable()); a[1] = a[1].add(t.igst()); a[2] = a[2].add(t.cgst()); a[3] = a[3].add(t.sgst());
        String code = Gst.hsnFor(l.item());
        String hk = (registered ? "B2B" : "B2C") + "|" + code + "|" + l.gstPct().stripTrailingZeros().toPlainString();
        Hsn h = hsn.get(hk);
        BigDecimal qty = n.returnsGoods() ? l.qtyMt().multiply(sign) : BigDecimal.ZERO, value = t.total().multiply(sign);
        hsn.put(hk, h == null ? new Hsn(registered, code, description(code), l.gstPct().stripTrailingZeros(), qty, value, t.taxable().multiply(sign), t.igst().multiply(sign), t.cgst().multiply(sign), t.sgst().multiply(sign))
            : new Hsn(registered, code, h.description(), h.rate(), h.qtyMt().add(qty), h.value().add(value), h.taxable().add(t.taxable().multiply(sign)),
                h.igst().add(t.igst().multiply(sign)), h.cgst().add(t.cgst().multiply(sign)), h.sgst().add(t.sgst().multiply(sign))));
      }
      List<RateRow> taxed = new ArrayList<>();
      for (Map.Entry<BigDecimal, BigDecimal[]> e : byRate.entrySet()) {
        BigDecimal[] a = e.getValue();
        if (e.getKey().signum() == 0) {
          exempt.merge((inter ? "INTER" : "INTRA") + (registered ? "B2B" : "B2C"), a[0].multiply(sign), BigDecimal::add);
          ex = ex.add(a[0].multiply(sign));
          continue;
        }
        taxed.add(new RateRow(e.getKey(), a[0], a[1], a[2], a[3]));
        tx = tx.add(a[0].multiply(sign)); ig = ig.add(a[1].multiply(sign)); cg = cg.add(a[2].multiply(sign)); sg = sg.add(a[3].multiply(sign));
        if (!registered && inter) {
          BigDecimal[] u = interUnreg.computeIfAbsent(n.placeOfSupply(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
          u[0] = u[0].add(a[0].multiply(sign)); u[1] = u[1].add(a[1].multiply(sign));
        }
      }
      if (taxed.isEmpty()) continue;
      NoteRows rows = new NoteRows(n.noteNo(), n.kind(), n.date(), n.customerName(), ctin, n.placeOfSupply(), n.originalInvoiceNo(), n.originalDate(), n.value(), taxed);
      if (registered) cdnr.add(rows);
      else if (inter && n.originalValue().compareTo(B2CL_LIMIT) > 0) cdnur.add(rows);
      else for (RateRow r : taxed) {
        String key = (inter ? "INTER" : "INTRA") + "|" + n.placeOfSupply() + "|" + r.rate().toPlainString();
        B2cs c = b2cs.get(key);
        B2cs add = new B2cs(inter ? "INTER" : "INTRA", n.placeOfSupply(), r.rate(), r.taxable().multiply(sign), r.igst().multiply(sign), r.cgst().multiply(sign), r.sgst().multiply(sign));
        b2cs.put(key, c == null ? add : new B2cs(c.supplyType(), c.placeOfSupply(), c.rate(), c.taxable().add(add.taxable()), c.igst().add(add.igst()), c.cgst().add(add.cgst()), c.sgst().add(add.sgst())));
      }
    }
    List<DocSeries> docs = new ArrayList<>(documents(invoices, checks));
    docs.addAll(documentSeries("CREDIT", notes.stream().filter(x -> "C".equals(x.kind())).map(Note::noteNo).toList(), checks));
    docs.addAll(documentSeries("DEBIT", notes.stream().filter(x -> "D".equals(x.kind())).map(Note::noteNo).toList(), checks));
    List<Exempt> exemptRows = exempt.entrySet().stream().map(e -> new Exempt(e.getKey(), e.getValue())).toList();
    return new Report(period, gstin, b2b, b2cl, List.copyOf(b2cs.values()), exemptRows, List.copyOf(hsn.values()), docs,
        new Summary3b(tx, ig, cg, sg, ex, interUnreg), checks, invoices.size(), cdnr, cdnur, notes.size());
  }

  /** Invoice series (prefix before the running number): first, last, how many, and numbers missing in between. */
  static List<DocSeries> documents(List<Invoice> invoices, List<Check> checks) {
    return documentSeries("INVOICE", invoices.stream().map(Invoice::invoiceNo).toList(), checks);
  }

  static List<DocSeries> documentSeries(String kind, List<String> numbers, List<Check> checks) {
    Map<String, List<Integer>> series = new TreeMap<>();
    Map<String, Integer> width = new LinkedHashMap<>();
    for (String no : numbers) {
      Matcher m = SERIES.matcher(no);
      if (!m.matches()) { checks.add(new Check("WARNING", no, "Document number has no running number")); continue; }
      series.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(Integer.parseInt(m.group(2)));
      width.put(m.group(1), m.group(2).length());
    }
    List<DocSeries> out = new ArrayList<>();
    for (Map.Entry<String, List<Integer>> e : series.entrySet()) {
      List<Integer> n = e.getValue().stream().sorted(Comparator.naturalOrder()).toList();
      int first = n.get(0), last = n.get(n.size() - 1), distinct = (int) n.stream().distinct().count();
      int missing = last - first + 1 - distinct;
      String fmt = "%0" + width.get(e.getKey()) + "d";
      if (missing > 0) checks.add(new Check("WARNING", e.getKey() + String.format(fmt, first) + " to " + e.getKey() + String.format(fmt, last),
          missing + (missing == 1 ? " number is" : " numbers are") + " missing in this series; report them as cancelled or explain"));
      if (distinct < n.size()) checks.add(new Check("ERROR", e.getKey(), "A number is used twice in this series"));
      out.add(new DocSeries(kind, e.getKey(), e.getKey() + String.format(fmt, first), e.getKey() + String.format(fmt, last), distinct, missing));
    }
    return out;
  }

  /** The GST return period of a date, as the portal writes it (MMYYYY). */
  public static String portalPeriod(YearMonth p) { return String.format("%02d%d", p.getMonthValue(), p.getYear()); }

  /** A return is filed once, with its acknowledgement (ARN: 15 characters), for a month that has ended. */
  public static void requireFiling(String returnType, YearMonth period, String arn, LocalDate today) {
    if (!"GSTR1".equals(returnType) && !"GSTR3B".equals(returnType)) throw new GstReturnRuleViolation("Return is GSTR1 or GSTR3B");
    if (!period.isBefore(YearMonth.from(today))) throw new GstReturnRuleViolation("A return is filed after its month ends");
    if (arn == null || !arn.trim().toUpperCase().matches("[A-Z0-9]{15}")) throw new GstReturnRuleViolation("Give the ARN from the GST portal (15 letters and digits)");
  }

  public static BigDecimal r2(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }
  static BigDecimal mtToQtl(BigDecimal mt) { return mt.multiply(TEN); }
}
