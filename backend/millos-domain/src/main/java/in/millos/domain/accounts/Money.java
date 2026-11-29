package in.millos.domain.accounts;

import java.math.BigDecimal;
import java.util.Set;

/**
 * How money moved, and the Income Tax cash limits a rice mill meets every day:
 * Sec 269ST — no receipt of ₹2,00,000 or more in cash from one person in a day;
 * Sec 40A(3) — a cash payment above ₹10,000 to one person in a day is not deductible, except (Rule 6DD) payment to the
 * cultivator for his own produce, which is how farmers are paid for paddy.
 */
public final class Money {
  public static final BigDecimal CASH_RECEIPT_LIMIT = new BigDecimal("200000");
  public static final BigDecimal CASH_PAYMENT_LIMIT = new BigDecimal("10000");
  public static final Set<String> MODES = Set.of("CASH", "NEFT", "RTGS", "IMPS", "UPI", "CHEQUE");
  private Money() {}

  /** Bank modes carry the bank's reference: UTR for transfers (alphanumeric), UPI reference (12 digits), cheque number (6 digits). */
  public static String requireReference(String mode, String reference) {
    if (mode == null || !MODES.contains(mode)) throw new AccountsRuleViolation("Mode must be one of CASH, NEFT, RTGS, IMPS, UPI, CHEQUE");
    String r = reference == null ? "" : reference.trim().toUpperCase().replaceAll("\\s", "");
    switch (mode) {
      case "CASH" -> { return r.isEmpty() ? null : r; }
      case "CHEQUE" -> { if (!r.matches("\\d{6}")) throw new AccountsRuleViolation("A cheque number has 6 digits"); }
      case "UPI" -> { if (!r.matches("\\d{12}")) throw new AccountsRuleViolation("A UPI reference has 12 digits"); }
      default -> { if (!r.matches("[A-Z0-9]{12,22}")) throw new AccountsRuleViolation("Give the bank's UTR for the " + mode + " transfer (12 to 22 letters and digits)"); }
    }
    return r;
  }

  /** cashAlreadyToday: cash already received from this person today, before this receipt. */
  public static void requireCashReceiptAllowed(String mode, BigDecimal amount, BigDecimal cashAlreadyToday) {
    if (!"CASH".equals(mode)) return;
    BigDecimal day = amount.add(cashAlreadyToday == null ? BigDecimal.ZERO : cashAlreadyToday);
    if (day.compareTo(CASH_RECEIPT_LIMIT) >= 0)
      throw new AccountsRuleViolation("Cash of ₹2,00,000 or more from one person in a day is not allowed (Income Tax Sec 269ST); take it by bank transfer");
  }

  /** Farmers paid for their own paddy are exempt (Rule 6DD); everyone else is limited to ₹10,000 cash a day. */
  public static void requireCashPaymentAllowed(String mode, BigDecimal amount, BigDecimal cashAlreadyToday, boolean payeeIsCultivator) {
    if (!"CASH".equals(mode) || payeeIsCultivator) return;
    BigDecimal day = amount.add(cashAlreadyToday == null ? BigDecimal.ZERO : cashAlreadyToday);
    if (day.compareTo(CASH_PAYMENT_LIMIT) > 0)
      throw new AccountsRuleViolation("Cash above ₹10,000 a day to one payee is not allowed as an expense (Income Tax Sec 40A(3)); pay by bank transfer");
  }

  /** A payment above the mill's threshold waits for the owner or mill manager, never the person who entered it. */
  public static void requireApproval(boolean approver, String requestedBy, String approvedBy, boolean approve, String reason) {
    if (!approver) throw new AccountsRuleViolation("Only the owner or mill manager can approve a payment");
    if (approvedBy != null && approvedBy.equals(requestedBy)) throw new AccountsRuleViolation("The person who entered the payment cannot also approve it");
    if (!approve && (reason == null || reason.isBlank())) throw new AccountsRuleViolation("Give the reason for rejecting the payment");
  }
}
