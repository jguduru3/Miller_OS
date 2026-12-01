package in.millos.domain.ledger;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The standard accounts the ledger posts MillOS's records to (codes 1000-5999), grouped as Indian final accounts are
 * read. A mill adds its own accounts from 6000 (rent, electricity, depreciation, loans, fixed assets...).
 */
public final class ChartOfAccounts {
  private ChartOfAccounts() {}
  public enum Kind { ASSET, LIABILITY, EQUITY, INCOME, EXPENSE }
  public record Account(String code, String name, Kind kind, String group) {}

  public static final Map<String, Account> STANDARD = new LinkedHashMap<>();
  static void a(String code, String name, Kind kind, String group) { STANDARD.put(code, new Account(code, name, kind, group)); }
  static {
    a("1100", "Cash in hand", Kind.ASSET, "Current assets");
    a("1110", "Bank", Kind.ASSET, "Current assets");
    a("1200", "Sundry debtors (customers)", Kind.ASSET, "Current assets");
    a("1210", "Advances to suppliers", Kind.ASSET, "Current assets");
    a("1220", "Advances to workers", Kind.ASSET, "Current assets");
    a("2100", "Sundry creditors (paddy sellers)", Kind.LIABILITY, "Current liabilities");
    a("2110", "Brokerage payable", Kind.LIABILITY, "Current liabilities");
    a("2120", "Wages payable", Kind.LIABILITY, "Current liabilities");
    a("2130", "PF payable", Kind.LIABILITY, "Current liabilities");
    a("2140", "ESI payable", Kind.LIABILITY, "Current liabilities");
    a("2200", "Output CGST", Kind.LIABILITY, "Duties and taxes");
    a("2210", "Output SGST", Kind.LIABILITY, "Duties and taxes");
    a("2220", "Output IGST", Kind.LIABILITY, "Duties and taxes");
    a("3100", "Capital", Kind.EQUITY, "Capital");
    a("3200", "Opening balances", Kind.EQUITY, "Capital");
    a("4100", "Sales", Kind.INCOME, "Revenue from operations");
    a("4110", "Sales returns and allowances (credit notes)", Kind.INCOME, "Revenue from operations");
    a("4120", "Sales adjustments (debit notes)", Kind.INCOME, "Revenue from operations");
    a("4200", "Hamali recovered from sellers", Kind.INCOME, "Other income");
    a("5100", "Paddy purchases", Kind.EXPENSE, "Cost of materials");
    a("5110", "Opening stock brought in", Kind.EXPENSE, "Cost of materials");
    a("5200", "Wages and labour", Kind.EXPENSE, "Employee and labour costs");
    a("5300", "Brokerage", Kind.EXPENSE, "Direct expenses");
    a("5900", "Rounding differences", Kind.EXPENSE, "Other expenses");
  }

  /** Balance as it reads on a statement: debit balance for assets and expenses, credit balance for the rest. */
  public static java.math.BigDecimal natural(Kind k, java.math.BigDecimal debit, java.math.BigDecimal credit) {
    return k == Kind.ASSET || k == Kind.EXPENSE ? debit.subtract(credit) : credit.subtract(debit);
  }

  public static Kind kindOfCustom(String k) {
    try { return Kind.valueOf(k); } catch (RuntimeException e) { throw new IllegalArgumentException("Kind is ASSET, LIABILITY, EQUITY, INCOME or EXPENSE"); }
  }
}
