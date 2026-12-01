package in.millos.app.ledger;

import in.millos.app.accounts.BankStatementService;
import in.millos.app.audit.AuditService;
import in.millos.domain.ledger.ChartOfAccounts;
import in.millos.domain.ledger.ChartOfAccounts.Account;
import in.millos.domain.ledger.ChartOfAccounts.Kind;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Final accounts for a plant. The ledger is derived from the records MillOS keeps (each a balanced voucher) plus journal
 * entries; stock is valued as on the bank statement (custody stock excluded; items without a rate named). Management
 * accounts: the statutory ones are the CA's, from Tally.
 */
@Service
public class LedgerService {
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final BankStatementService stock;
  public LedgerService(JdbcClient jdbc, AuditService audit, BankStatementService stock) { this.jdbc = jdbc; this.audit = audit; this.stock = stock; }

  public static class LedgerRuleViolation extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public LedgerRuleViolation(String m) { super(m); }
  }

  /** Every posting between two dates (inclusive): date, source, reference, account, debit, credit. Balanced per voucher. */
  static final String POSTINGS = """
      with prm as (select ?::uuid as plant, ?::date as dfrom, ?::date as dto),
      d as (select * from dispatch where plant_id = (select plant from prm)),
      n as (select n.*, d.invoice_no from sales_note n join dispatch d on d.id = n.dispatch_id where d.plant_id = (select plant from prm) and n.status = 'ISSUED'),
      r as (select * from receipt r where plant_id = (select plant from prm) and not exists (select 1 from receipt_cancellation c where c.receipt_id = r.id)),
      b as (select *, (created_at at time zone 'Asia/Kolkata')::date as dt from purchase_bill where plant_id = (select plant from prm) and status <> 'CANCELLED'),
      p as (select * from payment where plant_id = (select plant from prm) and status = 'PAID'),
      ws as (select s.id, s.to_date, sum(l.gross) gross, sum(l.net) net, sum(l.pf_employee) pfe, sum(l.pf_employer) pfr, sum(l.esi_employee) esie,
                    sum(l.esi_employer) esir, sum(l.advance_recovered) adv
             from wage_sheet s join wage_line l on l.sheet_id = s.id where s.plant_id = (select plant from prm) and s.approved_at is not null group by s.id, s.to_date),
      wp as (select l.*, s.plant_id from wage_line l join wage_sheet s on s.id = l.sheet_id where s.plant_id = (select plant from prm) and l.paid_on is not null),
      wa as (select a.* from worker_advance a join worker w on w.id = a.worker_id where w.plant_id = (select plant from prm)),
      os as (select (occurred_at at time zone 'Asia/Kolkata')::date as dt, item, round(qty_mt * 10 * rate_per_qtl, 2) as v from stock_ledger
             where plant_id = (select plant from prm) and movement = 'OPENING' and rate_per_qtl > 0 and item not like 'CUSTODY-%'),
      j as (select e.entry_date, e.entry_no, e.narration, l.account_code, l.debit, l.credit from journal_entry e join journal_line l on l.entry_id = e.id where e.plant_id = (select plant from prm)),
      all_rows(dt, source, ref, code, dr, cr) as (
        select invoice_date, 'Sales invoice', invoice_no, '1200', total, 0 from d
        union all select invoice_date, 'Sales invoice', invoice_no, '4100', 0, taxable from d
        union all select invoice_date, 'Sales invoice', invoice_no, '2200', 0, cgst from d where cgst <> 0
        union all select invoice_date, 'Sales invoice', invoice_no, '2210', 0, sgst from d where sgst <> 0
        union all select invoice_date, 'Sales invoice', invoice_no, '2220', 0, igst from d where igst <> 0
        union all select invoice_date, 'Sales invoice', invoice_no, '5900', greatest(taxable + cgst + sgst + igst - total, 0), greatest(total - taxable - cgst - sgst - igst, 0) from d
          where taxable + cgst + sgst + igst <> total
        union all select note_date, 'Credit note', note_no, '4110', taxable, 0 from n where kind = 'CREDIT'
        union all select note_date, 'Credit note', note_no, '2200', cgst, 0 from n where kind = 'CREDIT' and cgst <> 0
        union all select note_date, 'Credit note', note_no, '2210', sgst, 0 from n where kind = 'CREDIT' and sgst <> 0
        union all select note_date, 'Credit note', note_no, '2220', igst, 0 from n where kind = 'CREDIT' and igst <> 0
        union all select note_date, 'Credit note', note_no, '1200', 0, total from n where kind = 'CREDIT'
        union all select note_date, 'Debit note', note_no, '1200', total, 0 from n where kind = 'DEBIT'
        union all select note_date, 'Debit note', note_no, '4120', 0, taxable from n where kind = 'DEBIT'
        union all select note_date, 'Debit note', note_no, '2200', 0, cgst from n where kind = 'DEBIT' and cgst <> 0
        union all select note_date, 'Debit note', note_no, '2210', 0, sgst from n where kind = 'DEBIT' and sgst <> 0
        union all select note_date, 'Debit note', note_no, '2220', 0, igst from n where kind = 'DEBIT' and igst <> 0
        union all select n.note_date, case when n.kind = 'CREDIT' then 'Credit note' else 'Debit note' end, n.note_no, '5900',
                         case when n.kind = 'CREDIT' then greatest(n.total - n.taxable - n.cgst - n.sgst - n.igst, 0) else greatest(n.taxable + n.cgst + n.sgst + n.igst - n.total, 0) end,
                         case when n.kind = 'CREDIT' then greatest(n.taxable + n.cgst + n.sgst + n.igst - n.total, 0) else greatest(n.total - n.taxable - n.cgst - n.sgst - n.igst, 0) end
          from n where n.taxable + n.cgst + n.sgst + n.igst <> n.total
        union all select received_on, 'Receipt', receipt_no, case when mode = 'CASH' then '1100' else '1110' end, amount, 0 from r
        union all select received_on, 'Receipt', receipt_no, '1200', 0, amount from r
        union all select dt, 'Purchase bill', bill_no, '5100', paddy_value, 0 from b
        union all select dt, 'Purchase bill', bill_no, '2100', 0, net_payable from b
        union all select dt, 'Purchase bill', bill_no, '1210', 0, advance_adjusted from b where advance_adjusted > 0
        union all select dt, 'Purchase bill', bill_no, '4200', greatest(net_payable + advance_adjusted - paddy_value, 0), greatest(paddy_value - advance_adjusted - net_payable, 0) from b
          where paddy_value - advance_adjusted - net_payable <> 0
        union all select dt, 'Purchase bill', bill_no, '5300', broker_commission, 0 from b where broker_commission > 0
        union all select dt, 'Purchase bill', bill_no, '2110', 0, broker_commission from b where broker_commission > 0
        union all select paid_on, 'Payment', payment_no, '2100', amount, 0 from p
        union all select paid_on, 'Payment', payment_no, case when mode = 'CASH' then '1100' else '1110' end, 0, amount from p
        union all select to_date, 'Wage sheet', id::text, '5200', gross + pfr + esir, 0 from ws
        union all select to_date, 'Wage sheet', id::text, '2120', 0, net from ws
        union all select to_date, 'Wage sheet', id::text, '2130', 0, pfe + pfr from ws where pfe + pfr <> 0
        union all select to_date, 'Wage sheet', id::text, '2140', 0, esie + esir from ws where esie + esir <> 0
        union all select to_date, 'Wage sheet', id::text, '1220', 0, adv from ws where adv <> 0
        union all select to_date, 'Wage sheet', id::text, '5900', greatest(net + pfe + esie + adv - gross, 0), greatest(gross - net - pfe - esie - adv, 0) from ws
          where gross - net - pfe - esie - adv <> 0
        union all select paid_on, 'Wage payment', sheet_id::text, '2120', net, 0 from wp
        union all select paid_on, 'Wage payment', sheet_id::text, case when paid_mode = 'CASH' then '1100' else '1110' end, 0, net from wp
        union all select given_on, 'Worker advance', id::text, '1220', amount, 0 from wa
        union all select given_on, 'Worker advance', id::text, case when mode = 'CASH' then '1100' else '1110' end, 0, amount from wa
        union all select dt, 'Opening stock', item, '5110', v, 0 from os
        union all select dt, 'Opening stock', item, '3200', 0, v from os
        union all select entry_date, 'Journal', entry_no, account_code, debit, credit from j)
      select dt, source, ref, code, dr::numeric(16,2) as debit, cr::numeric(16,2) as credit from all_rows
      where dt between (select dfrom from prm) and (select dto from prm) and (dr <> 0 or cr <> 0)""";

  List<Map<String, Object>> postings(UUID plant, LocalDate from, LocalDate to) {
    return jdbc.sql(POSTINGS + " order by dt, source, ref, code").params(plant, Date.valueOf(from), Date.valueOf(to)).query().listOfRows();
  }

  Map<String, Account> accounts() {
    Map<String, Account> all = new LinkedHashMap<>(ChartOfAccounts.STANDARD);
    jdbc.sql("select code, name, kind, grp from ledger_account where tenant_id = current_tenant() order by code").query().listOfRows()
        .forEach(r -> all.put((String) r.get("code"), new Account((String) r.get("code"), (String) r.get("name"), Kind.valueOf((String) r.get("kind")), (String) r.get("grp"))));
    return all;
  }

  static final LocalDate EPOCH = LocalDate.of(2000, 1, 1);

  /** Debit and credit totals per account, and each account's natural balance. */
  Map<String, BigDecimal[]> totals(UUID plant, LocalDate from, LocalDate to) {
    Map<String, BigDecimal[]> t = new TreeMap<>();
    jdbc.sql("select code, sum(debit) dr, sum(credit) cr from (" + POSTINGS + ") x group by code")
        .params(plant, Date.valueOf(from), Date.valueOf(to)).query().listOfRows()
        .forEach(r -> t.put((String) r.get("code"), new BigDecimal[] {(BigDecimal) r.get("dr"), (BigDecimal) r.get("cr")}));
    return t;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> trialBalance(UUID plant, LocalDate asOf) {
    Map<String, Account> acc = accounts();
    List<Map<String, Object>> rows = new ArrayList<>();
    BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
    for (Map.Entry<String, BigDecimal[]> e : totals(plant, EPOCH, asOf).entrySet()) {
      BigDecimal net = e.getValue()[0].subtract(e.getValue()[1]);
      if (net.signum() == 0) continue;
      Account a = acc.getOrDefault(e.getKey(), new Account(e.getKey(), "Unknown account " + e.getKey(), Kind.EXPENSE, "Unclassified"));
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("code", a.code()); m.put("name", a.name()); m.put("kind", a.kind().name()); m.put("group", a.group());
      m.put("debit", net.signum() > 0 ? net : BigDecimal.ZERO); m.put("credit", net.signum() < 0 ? net.negate() : BigDecimal.ZERO);
      dr = dr.add(net.max(BigDecimal.ZERO)); cr = cr.add(net.min(BigDecimal.ZERO).negate());
      rows.add(m);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("asOf", asOf.toString()); out.put("rows", rows); out.put("totalDebit", dr); out.put("totalCredit", cr); out.put("balanced", dr.compareTo(cr) == 0);
    return out;
  }

  BigDecimal stockValue(UUID plant, LocalDate on) { return (BigDecimal) stock.statement(plant, on).get("stockValue"); }

  @SuppressWarnings("unchecked")
  @Transactional(readOnly = true)
  public Map<String, Object> profitAndLoss(UUID plant, LocalDate from, LocalDate to) {
    if (from.isAfter(to)) throw new LedgerRuleViolation("Choose a period: from on or before to");
    Map<String, Account> acc = accounts();
    Map<String, BigDecimal[]> t = totals(plant, from, to);
    List<Map<String, Object>> income = new ArrayList<>(), expense = new ArrayList<>();
    BigDecimal inc = BigDecimal.ZERO, exp = BigDecimal.ZERO;
    for (Map.Entry<String, BigDecimal[]> e : t.entrySet()) {
      Account a = acc.get(e.getKey());
      if (a == null || (a.kind() != Kind.INCOME && a.kind() != Kind.EXPENSE)) continue;
      BigDecimal v = ChartOfAccounts.natural(a.kind(), e.getValue()[0], e.getValue()[1]);
      if (v.signum() == 0) continue;
      Map<String, Object> m = new LinkedHashMap<>(); m.put("code", a.code()); m.put("name", a.name()); m.put("group", a.group()); m.put("amount", v);
      if (a.kind() == Kind.INCOME) { income.add(m); inc = inc.add(v); } else { expense.add(m); exp = exp.add(v); }
    }
    Map<String, Object> opening = stock.statement(plant, from.minusDays(1)), closing = stock.statement(plant, to);
    BigDecimal open = (BigDecimal) opening.get("stockValue"), close = (BigDecimal) closing.get("stockValue");
    BigDecimal change = close.subtract(open);
    BigDecimal profit = inc.subtract(exp).add(change);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("from", from.toString()); out.put("to", to.toString());
    out.put("income", income); out.put("totalIncome", inc); out.put("expenses", expense); out.put("totalExpenses", exp);
    out.put("openingStock", open); out.put("closingStock", close); out.put("stockChange", change);
    out.put("unpricedStock", closing.get("unpriced"));
    out.put("netProfit", profit);
    return out;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> balanceSheet(UUID plant, LocalDate asOf) {
    Map<String, Account> acc = accounts();
    Map<String, BigDecimal[]> t = totals(plant, EPOCH, asOf);
    Map<String, List<Map<String, Object>>> sides = new LinkedHashMap<>();
    for (String s : List.of("ASSET", "LIABILITY", "EQUITY")) sides.put(s, new ArrayList<>());
    BigDecimal assets = BigDecimal.ZERO, liabilities = BigDecimal.ZERO, equity = BigDecimal.ZERO, pl = BigDecimal.ZERO;
    for (Map.Entry<String, BigDecimal[]> e : t.entrySet()) {
      Account a = acc.getOrDefault(e.getKey(), new Account(e.getKey(), "Unknown account " + e.getKey(), Kind.EXPENSE, "Unclassified"));
      BigDecimal v = ChartOfAccounts.natural(a.kind(), e.getValue()[0], e.getValue()[1]);
      if (a.kind() == Kind.INCOME) { pl = pl.add(v); continue; }
      if (a.kind() == Kind.EXPENSE) { pl = pl.subtract(v); continue; }
      if (v.signum() == 0) continue;
      Map<String, Object> m = new LinkedHashMap<>(); m.put("code", a.code()); m.put("name", a.name()); m.put("group", a.group()); m.put("amount", v);
      sides.get(a.kind().name()).add(m);
      if (a.kind() == Kind.ASSET) assets = assets.add(v); else if (a.kind() == Kind.LIABILITY) liabilities = liabilities.add(v); else equity = equity.add(v);
    }
    BigDecimal stockNow = stockValue(plant, asOf);
    Map<String, Object> st = new LinkedHashMap<>(); st.put("code", "STOCK"); st.put("name", "Closing stock (valued as on the bank statement)"); st.put("group", "Current assets"); st.put("amount", stockNow);
    sides.get("ASSET").add(st);
    assets = assets.add(stockNow);
    BigDecimal retained = pl.add(stockNow);   // profit to date: the ledger's income less expenses, with the stock on hand
    Map<String, Object> re = new LinkedHashMap<>(); re.put("code", "PL"); re.put("name", "Profit and loss to date"); re.put("group", "Reserves and surplus"); re.put("amount", retained);
    sides.get("EQUITY").add(re);
    equity = equity.add(retained);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("asOf", asOf.toString()); out.put("assets", sides.get("ASSET")); out.put("liabilities", sides.get("LIABILITY")); out.put("equity", sides.get("EQUITY"));
    out.put("totalAssets", assets); out.put("totalLiabilitiesAndEquity", liabilities.add(equity)); out.put("balanced", assets.compareTo(liabilities.add(equity)) == 0);
    return out;
  }

  public record JournalLine(String accountCode, BigDecimal debit, BigDecimal credit, String party) {}
  public record JournalRequest(UUID plantId, LocalDate date, String narration, List<JournalLine> lines) {}

  @Transactional
  public Map<String, Object> postJournal(JournalRequest r, Authentication who) {
    if (r.plantId() == null || r.date() == null) throw new LedgerRuleViolation("Choose the plant and the date");
    if (r.narration() == null || r.narration().trim().length() < 5) throw new LedgerRuleViolation("Give a narration (at least 5 characters), for example Rent for November");
    if (r.lines() == null || r.lines().size() < 2) throw new LedgerRuleViolation("A journal entry has at least two lines");
    Map<String, Account> acc = accounts();
    BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
    for (JournalLine l : r.lines()) {
      BigDecimal d = l.debit() == null ? BigDecimal.ZERO : l.debit(), c = l.credit() == null ? BigDecimal.ZERO : l.credit();
      if (!acc.containsKey(l.accountCode())) throw new LedgerRuleViolation("Account " + l.accountCode() + " is not in the chart of accounts");
      if (d.signum() < 0 || c.signum() < 0 || (d.signum() > 0) == (c.signum() > 0)) throw new LedgerRuleViolation("Each line is either a debit or a credit, above zero");
      dr = dr.add(d); cr = cr.add(c);
    }
    if (dr.compareTo(cr) != 0) throw new LedgerRuleViolation("Debits " + dr.toPlainString() + " and credits " + cr.toPlainString() + " do not balance");
    long n = jdbc.sql("select count(*) from journal_entry where tenant_id = current_tenant()").query(Long.class).single() + 1;
    String no = String.format(Locale.ROOT, "JV-%05d", n);
    UUID id = jdbc.sql("insert into journal_entry(tenant_id, plant_id, entry_no, entry_date, narration, created_by) values (current_tenant(), ?, ?, ?, ?, ?) returning id")
        .params(r.plantId(), no, Date.valueOf(r.date()), r.narration().trim(), who.getName()).query(UUID.class).single();
    for (JournalLine l : r.lines())
      jdbc.sql("insert into journal_line(tenant_id, entry_id, account_code, debit, credit, party) values (current_tenant(), ?, ?, ?, ?, ?)")
          .params(id, l.accountCode(), l.debit() == null ? BigDecimal.ZERO : l.debit(), l.credit() == null ? BigDecimal.ZERO : l.credit(), l.party()).update();
    audit.record(who.getName(), "ledger.journal", no, null, r.narration().trim() + " · " + dr.toPlainString(), null);
    return Map.of("id", id, "entryNo", no);
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> journals(UUID plant) {
    return jdbc.sql("""
        select e.id, e.entry_no, e.entry_date, e.narration, e.created_by, json_agg(json_build_object('account', l.account_code, 'debit', l.debit, 'credit', l.credit) order by l.id)::text as lines
        from journal_entry e join journal_line l on l.entry_id = e.id where e.plant_id = ? group by e.id order by e.entry_date desc, e.entry_no desc limit 200""").param(plant).query().listOfRows();
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> chart() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Account a : accounts().values()) { Map<String, Object> m = new LinkedHashMap<>(); m.put("code", a.code()); m.put("name", a.name()); m.put("kind", a.kind().name()); m.put("group", a.group());
      m.put("standard", ChartOfAccounts.STANDARD.containsKey(a.code())); out.add(m); }
    return out;
  }

  public record AccountRequest(String code, String name, String kind, String group) {}

  @Transactional
  public Map<String, Object> addAccount(AccountRequest r, Authentication who) {
    String code = r.code() == null ? "" : r.code().trim();
    if (!code.matches("[6-9]\\d{3}")) throw new LedgerRuleViolation("Your accounts use codes 6000 to 9999, for example 6100 Rent");
    Kind k = ChartOfAccounts.kindOfCustom(r.kind() == null ? "" : r.kind().trim().toUpperCase(Locale.ROOT));
    if (r.name() == null || r.name().trim().length() < 2) throw new LedgerRuleViolation("Give the account a name");
    if (jdbc.sql("select count(*) from ledger_account where tenant_id = current_tenant() and code = ?").param(code).query(Long.class).single() > 0)
      throw new LedgerRuleViolation("Account " + code + " already exists");
    jdbc.sql("insert into ledger_account(tenant_id, code, name, kind, grp, created_by) values (current_tenant(), ?, ?, ?, ?, ?)")
        .params(code, r.name().trim(), k.name(), r.group() == null || r.group().isBlank() ? defaultGroup(k) : r.group().trim(), who.getName()).update();
    audit.record(who.getName(), "ledger.account", code, null, r.name().trim() + " · " + k, null);
    return Map.of("code", code);
  }

  static String defaultGroup(Kind k) {
    return switch (k) { case ASSET -> "Fixed assets"; case LIABILITY -> "Loans"; case EQUITY -> "Capital"; case INCOME -> "Other income"; case EXPENSE -> "Indirect expenses"; };
  }
}
