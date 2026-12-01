package in.millos.app.accounts;

import in.millos.domain.accounts.DrawingPower;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The monthly stock statement a mill files with its bank for a cash-credit limit: stock held on a date valued item by item,
 * eligible receivables, sundry creditors, and the drawing power. Paddy is valued at the landed cost of the last 90 days'
 * purchases, rice and by-products at the last 90 days' selling price, either from an opening rate when nothing else is
 * known; an item with no rate is named, never guessed. Custody paddy and rice (CMR) belong to the government and are
 * listed apart, never counted as the mill's stock.
 */
@Service
public class BankStatementService {
  private final JdbcClient jdbc;
  public BankStatementService(JdbcClient jdbc) { this.jdbc = jdbc; }

  BigDecimal setting(String key, String dflt) {
    return jdbc.sql("select value ->> ? from tenant_setting where key = 'bank'").param(key).query(String.class).optional()
        .filter(v -> v != null && !v.isBlank()).map(BigDecimal::new).orElse(new BigDecimal(dflt));
  }

  @Transactional(readOnly = true)
  public Map<String, Object> statement(UUID plantId, LocalDate asOf) {
    if (asOf == null) throw new IllegalArgumentException("Choose the date of the statement");
    BigDecimal stockMargin = setting("stockMarginPct", "25"), recMargin = setting("receivablesMarginPct", "40"),
        maxAge = setting("receivableMaxAgeDays", "90"), limit = setting("sanctionedLimitInr", "0");
    Date day = Date.valueOf(asOf), from = Date.valueOf(asOf.minusDays(90));
    List<Map<String, Object>> stock = jdbc.sql("""
        select item, sum(qty_mt) as qty_mt, sum(coalesce(bags, 0)) as bags from stock_ledger
        where plant_id = ? and (occurred_at at time zone 'Asia/Kolkata')::date <= ? group by item having sum(qty_mt) > 0.0005 order by item""")
        .params(plantId, day).query().listOfRows();
    BigDecimal paddyCost = jdbc.sql("""
        select case when sum(payable_qtl) > 0 then round(sum(paddy_value + coalesce(broker_commission, 0)) / sum(payable_qtl), 2) end
        from purchase_bill where plant_id = ? and paddy_value > 0 and (created_at at time zone 'Asia/Kolkata')::date between ? and ?""")
        .params(plantId, from, day).query(BigDecimal.class).optional().orElse(null);
    List<Map<String, Object>> lines = new ArrayList<>(), custody = new ArrayList<>(), unpriced = new ArrayList<>();
    BigDecimal stockValue = BigDecimal.ZERO;
    for (Map<String, Object> s : stock) {
      String item = (String) s.get("item");
      BigDecimal qty = (BigDecimal) s.get("qty_mt");
      Map<String, Object> line = new LinkedHashMap<>(s);
      if (item.toUpperCase().startsWith("CUSTODY-")) { custody.add(line); continue; }
      BigDecimal rate; String basis;
      if (item.toUpperCase().startsWith("PADDY") && paddyCost != null) { rate = paddyCost; basis = "purchase cost, last 90 days"; }
      else {
        rate = jdbc.sql("""
            select case when sum(l.qty_mt) > 0 then round(sum(l.qty_mt * ol.rate_per_qtl) / sum(l.qty_mt), 2) end
            from dispatch_line l join dispatch d on d.id = l.dispatch_id join sales_order_line ol on ol.id = l.order_line_id
            where d.plant_id = ? and l.item = ? and d.invoice_date between ? and ?""").params(plantId, item, from, day).query(BigDecimal.class).optional().orElse(null);
        basis = "selling price, last 90 days";
      }
      if (rate == null) {
        rate = jdbc.sql("select max(rate_per_qtl) from stock_ledger where plant_id = ? and item = ? and movement = 'OPENING' and rate_per_qtl > 0")
            .params(plantId, item).query(BigDecimal.class).optional().orElse(null);
        basis = "opening rate";
      }
      line.put("rate_per_qtl", rate);
      line.put("basis", rate == null ? null : basis);
      BigDecimal value = rate == null ? null : qty.multiply(BigDecimal.TEN).multiply(rate).setScale(2, RoundingMode.HALF_UP);
      line.put("value", value);
      if (value == null) unpriced.add(line); else stockValue = stockValue.add(value);
      lines.add(line);
    }
    BigDecimal receivables = jdbc.sql("""
        select coalesce(sum(total - settled), 0) from invoice_balance where plant_id = ? and total - settled > 0 and invoice_date <= ? and invoice_date > ?""")
        .params(plantId, day, Date.valueOf(asOf.minusDays(maxAge.longValue()))).query(BigDecimal.class).single();
    BigDecimal older = jdbc.sql("""
        select coalesce(sum(total - settled), 0) from invoice_balance where plant_id = ? and total - settled > 0 and invoice_date <= ?""")
        .params(plantId, day).query(BigDecimal.class).single().subtract(receivables);
    BigDecimal creditors = jdbc.sql("select coalesce(sum(net_payable - paid), 0) from bill_balance where plant_id = ? and net_payable - paid > 0 and bill_date <= ?")
        .params(plantId, day).query(BigDecimal.class).single();
    DrawingPower.Result dp = DrawingPower.compute(stockValue, receivables, creditors, stockMargin, recMargin, limit);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("asOf", asOf.toString());
    out.put("stock", lines); out.put("custody", custody); out.put("unpriced", unpriced.stream().map(u -> u.get("item")).toList());
    out.put("stockValue", stockValue.setScale(2, RoundingMode.HALF_UP));
    out.put("receivablesEligible", receivables); out.put("receivablesOlder", older); out.put("receivableMaxAgeDays", maxAge.intValue());
    out.put("creditors", creditors);
    out.put("stockMarginPct", stockMargin); out.put("receivablesMarginPct", recMargin);
    out.put("stockAfterMargin", dp.stockAfterMargin()); out.put("receivablesAfterMargin", dp.receivablesAfterMargin());
    out.put("computed", dp.computed()); out.put("sanctionedLimit", dp.limit()); out.put("drawingPower", dp.drawingPower());
    return out;
  }
}
