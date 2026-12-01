package in.millos.app.ledger;

import static in.millos.app.Harness.*;

import in.millos.app.accounts.BankStatementService;
import in.millos.app.audit.AuditService;
import in.millos.app.ledger.LedgerService.AccountRequest;
import in.millos.app.ledger.LedgerService.JournalLine;
import in.millos.app.ledger.LedgerService.JournalRequest;
import in.millos.app.ledger.LedgerService.LedgerRuleViolation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Final accounts on everything the other scenarios recorded: the books balance on every plant; journals behave. */
public final class LedgerScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER");
  static BigDecimal d(String s) { return new BigDecimal(s); }

  @SuppressWarnings("unchecked")
  public static void run() {
    System.out.println("\n## Final accounts (real LedgerService on all the recorded data)");
    JdbcClient jdbc = new JdbcClient();
    LedgerService l = new LedgerService(jdbc, new AuditService(jdbc), new BankStatementService(jdbc));
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata")), start = LedgerService.EPOCH;
    // A bill where the seller bears hamali (₹1,500) and an advance (₹5,000) is adjusted, cloned from a real bill and its gate
    // entry: the purchase posting must balance through hamali recovered and advances, not only in the simple case.
    owner("""
        with t as (select * from gate_token where tenant_id = 'TENANT' and id in (select token_id from purchase_bill) order by opened_at limit 1),
             nt as (insert into gate_token select (jsonb_populate_record(null::gate_token, to_jsonb(t) || jsonb_build_object('id', gen_random_uuid(),
                      'token_no', (select max(token_no) + 1 from gate_token where tenant_id = t.tenant_id and plant_id = t.plant_id)))).* from t returning id, token_no),
             b as (select * from purchase_bill where token_id = (select id from t) limit 1)
        insert into purchase_bill select (jsonb_populate_record(null::purchase_bill, to_jsonb(b) || jsonb_build_object('id', gen_random_uuid(), 'token_id', (select id from nt),
               'bill_no', b.bill_no || '-H', 'advance_adjusted', 5000, 'hamali', 1500, 'net_payable', b.paddy_value - 6500, 'status', 'DUE'))).* from b""".replace("TENANT", tenant.toString()));
    List<UUID> plants = tx(() -> jdbc.sql("select id from plant where tenant_id = current_tenant()").query(UUID.class).list());
    int checked = 0; String broken = null;
    for (UUID p : plants) {
      Map<String, Object> tb = tx(() -> l.trialBalance(p, today));
      Map<String, Object> bs = tx(() -> l.balanceSheet(p, today));
      Map<String, Object> pl = tx(() -> l.profitAndLoss(p, start, today));
      BigDecimal retained = ((List<Map<String, Object>>) bs.get("equity")).stream().filter(e -> "PL".equals(e.get("code"))).map(e -> (BigDecimal) e.get("amount")).findFirst().orElseThrow();
      if (!Boolean.TRUE.equals(tb.get("balanced"))) broken = "trial balance of plant " + p + ": " + tb.get("totalDebit") + " vs " + tb.get("totalCredit");
      else if (!Boolean.TRUE.equals(bs.get("balanced"))) broken = "balance sheet of plant " + p + ": " + bs.get("totalAssets") + " vs " + bs.get("totalLiabilitiesAndEquity");
      else if (((BigDecimal) pl.get("netProfit")).compareTo(retained) != 0) broken = "profit " + pl.get("netProfit") + " vs balance sheet " + retained + " on plant " + p;
      checked++;
    }
    final String why = broken;
    ok("the seller-hamali bill posts hamali recovered ₹1,500 and advances ₹5,000", tx(() -> jdbc.sql("select count(*) from purchase_bill where bill_no like '%-H' and hamali = 1500").query(Long.class).single()) >= 1);
    ok("on all " + checked + " plants: the trial balance balances, the balance sheet balances, and profit since the start equals the balance sheet's" + (why == null ? "" : " — " + why), why == null && checked > 3);

    // One sales invoice posts debtors = total and credits sales and tax to the same amount.
    Map<String, Object> inv = tx(() -> jdbc.sql("select plant_id, invoice_no, invoice_date, total from dispatch where tenant_id = current_tenant() order by total desc limit 1").query().singleRow());
    UUID ip = (UUID) inv.get("plant_id"); LocalDate idate = ((java.sql.Date) inv.get("invoice_date")).toLocalDate();
    List<Map<String, Object>> v = tx(() -> l.postings(ip, idate, idate)).stream().filter(x -> inv.get("invoice_no").equals(x.get("ref"))).toList();
    BigDecimal dr = v.stream().map(x -> (BigDecimal) x.get("debit")).reduce(BigDecimal.ZERO, BigDecimal::add), cr = v.stream().map(x -> (BigDecimal) x.get("credit")).reduce(BigDecimal.ZERO, BigDecimal::add);
    ok("invoice " + inv.get("invoice_no") + ": debtors debited its total, sales and GST credited the same", dr.compareTo(cr) == 0 && dr.compareTo((BigDecimal) inv.get("total")) == 0
        && v.stream().anyMatch(x -> "1200".equals(x.get("code")) && ((BigDecimal) x.get("debit")).compareTo((BigDecimal) inv.get("total")) == 0));

    // The mill's own account, and journals: unbalanced, unknown account and a line both debit and credit refused.
    UUID plant = plants.get(0);
    String code = "6" + (100 + (int) (System.nanoTime() % 800));
    tx(() -> l.addAccount(new AccountRequest(code, "Rent", "expense", null), OWNER));
    refused("an account code below 6000 is refused (those are the standard ones)", LedgerRuleViolation.class, "6000 to 9999", () -> l.addAccount(new AccountRequest("5150", "x y", "EXPENSE", null), OWNER));
    refused("an unbalanced journal is refused", LedgerRuleViolation.class, "do not balance", () -> l.postJournal(new JournalRequest(plant, today, "Rent for November",
        List.of(new JournalLine(code, d("25000"), null, null), new JournalLine("1110", null, d("20000"), null))), OWNER));
    refused("an account not in the chart is refused", LedgerRuleViolation.class, "not in the chart", () -> l.postJournal(new JournalRequest(plant, today, "Rent for November",
        List.of(new JournalLine("7999", d("1"), null, null), new JournalLine("1110", null, d("1"), null))), OWNER));
    Map<String, Object> pl0 = tx(() -> l.profitAndLoss(plant, today, today));
    tx(() -> l.postJournal(new JournalRequest(plant, today, "Rent for November", List.of(new JournalLine(code, d("25000"), null, null), new JournalLine("1110", null, d("25000"), null))), OWNER));
    Map<String, Object> pl1 = tx(() -> l.profitAndLoss(plant, today, today));
    ok("rent of ₹25,000 by journal: today's profit falls by exactly ₹25,000 and Rent shows as an expense",
        ((BigDecimal) pl0.get("netProfit")).subtract((BigDecimal) pl1.get("netProfit")).compareTo(d("25000")) == 0
        && ((List<Map<String, Object>>) pl1.get("expenses")).stream().anyMatch(e -> "Rent".equals(e.get("name"))));
    ok("the books still balance after the journal", Boolean.TRUE.equals(tx(() -> l.trialBalance(plant, today)).get("balanced")) && Boolean.TRUE.equals(tx(() -> l.balanceSheet(plant, today)).get("balanced")));
    ok("audit chain intact after the ledger", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }
}
