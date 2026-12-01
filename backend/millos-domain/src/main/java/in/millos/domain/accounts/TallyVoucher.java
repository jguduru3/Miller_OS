package in.millos.domain.accounts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * A voucher in Tally's XML import format. Debits are written as negative amounts with ISDEEMEDPOSITIVE Yes, credits as
 * positive with No; a voucher whose entries do not sum to zero is refused here rather than by Tally on import.
 */
public final class TallyVoucher {
  private final String type, number, narration, partyLedger;
  private final LocalDate date;
  private final List<String[]> entries = new ArrayList<>();
  private BigDecimal debits = BigDecimal.ZERO, credits = BigDecimal.ZERO;

  public TallyVoucher(String type, String number, LocalDate date, String partyLedger, String narration) {
    if (!List.of("Sales", "Purchase", "Receipt", "Payment", "Credit Note", "Debit Note").contains(type)) throw new AccountsRuleViolation("Unknown Tally voucher type " + type);
    this.type = type; this.number = number; this.date = date; this.partyLedger = partyLedger; this.narration = narration;
  }

  public TallyVoucher debit(String ledger, BigDecimal amount) { return add(ledger, amount, true); }
  public TallyVoucher credit(String ledger, BigDecimal amount) { return add(ledger, amount, false); }

  private TallyVoucher add(String ledger, BigDecimal amount, boolean debit) {
    if (amount == null || amount.signum() == 0) return this;
    if (amount.signum() < 0) throw new AccountsRuleViolation("Voucher " + number + ": amounts are positive; choose debit or credit");
    BigDecimal a = amount.setScale(2, RoundingMode.HALF_UP);
    if (debit) debits = debits.add(a); else credits = credits.add(a);
    entries.add(new String[]{ledger, debit ? "Yes" : "No", (debit ? a.negate() : a).toPlainString()});
    return this;
  }

  public boolean balanced() { return debits.compareTo(credits) == 0 && !entries.isEmpty(); }

  public String xml() {
    if (!balanced()) throw new AccountsRuleViolation("Voucher " + number + " does not balance: debits " + debits.toPlainString() + ", credits " + credits.toPlainString());
    StringBuilder b = new StringBuilder();
    b.append("<TALLYMESSAGE xmlns:UDF=\"TallyUDF\"><VOUCHER VCHTYPE=\"").append(esc(type)).append("\" ACTION=\"Create\">")
        .append("<DATE>").append(date.format(DateTimeFormatter.BASIC_ISO_DATE)).append("</DATE>")
        .append("<VOUCHERTYPENAME>").append(esc(type)).append("</VOUCHERTYPENAME>")
        .append("<VOUCHERNUMBER>").append(esc(number)).append("</VOUCHERNUMBER>")
        .append("<PARTYLEDGERNAME>").append(esc(partyLedger)).append("</PARTYLEDGERNAME>")
        .append("<NARRATION>").append(esc(narration)).append("</NARRATION>");
    for (String[] e : entries)
      b.append("<ALLLEDGERENTRIES.LIST><LEDGERNAME>").append(esc(e[0])).append("</LEDGERNAME><ISDEEMEDPOSITIVE>").append(e[1])
          .append("</ISDEEMEDPOSITIVE><AMOUNT>").append(e[2]).append("</AMOUNT></ALLLEDGERENTRIES.LIST>");
    return b.append("</VOUCHER></TALLYMESSAGE>").toString();
  }

  /** The import envelope around a day's or period's vouchers. */
  public static String envelope(String company, List<TallyVoucher> vouchers) {
    StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ENVELOPE><HEADER><TALLYREQUEST>Import Data</TALLYREQUEST></HEADER><BODY><IMPORTDATA>")
        .append("<REQUESTDESC><REPORTNAME>Vouchers</REPORTNAME><STATICVARIABLES><SVCURRENTCOMPANY>").append(esc(company))
        .append("</SVCURRENTCOMPANY></STATICVARIABLES></REQUESTDESC><REQUESTDATA>");
    for (TallyVoucher v : vouchers) b.append('\n').append(v.xml());
    return b.append("\n</REQUESTDATA></IMPORTDATA></BODY></ENVELOPE>\n").toString();
  }

  static String esc(String s) {
    if (s == null) return "";
    StringBuilder b = new StringBuilder();
    for (char c : s.toCharArray()) {
      switch (c) {
        case '&' -> b.append("&amp;"); case '<' -> b.append("&lt;"); case '>' -> b.append("&gt;");
        case '"' -> b.append("&quot;"); case '\'' -> b.append("&apos;");
        default -> { if (c >= 0x20 || c == '\t' || c == '\n') b.append(c); }
      }
    }
    return b.toString();
  }
}
