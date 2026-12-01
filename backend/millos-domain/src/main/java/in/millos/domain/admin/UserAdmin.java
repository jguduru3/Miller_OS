package in.millos.domain.admin;

import java.util.Set;

/**
 * Who may change who. The owner manages the mill's users; the mill always keeps at least one active owner; nobody removes
 * their own owner role or switches themselves off; platform roles are never handed out by a mill.
 */
public final class UserAdmin {
  public static final Set<String> ASSIGNABLE = Set.of("OWNER", "MILL_MANAGER", "GATE_WATCHMAN", "WEIGHBRIDGE_OPERATOR", "QC_MANAGER", "PURCHASE_MANAGER",
      "PRODUCTION_MANAGER", "STORE_MANAGER", "SALES", "ACCOUNTANT", "CA", "MAINTENANCE");
  private UserAdmin() {}

  public static void requireRoles(Set<String> roles) {
    if (roles == null || roles.isEmpty()) throw new AdminRuleViolation("Give the user at least one role");
    for (String r : roles) if (!ASSIGNABLE.contains(r)) throw new AdminRuleViolation("'" + r + "' is not a role a mill can assign");
  }

  /**
   * @param self          the change is to the person making it
   * @param wasOwner      the user is an active owner now
   * @param staysOwner    after the change the user is still an active owner
   * @param otherOwners   active owners other than this user
   */
  public static void requireOwnersKept(boolean self, boolean wasOwner, boolean staysOwner, long otherOwners) {
    if (self && wasOwner && !staysOwner) throw new AdminRuleViolation("You cannot remove your own owner role or switch yourself off; ask another owner");
    if (wasOwner && !staysOwner && otherOwners == 0) throw new AdminRuleViolation("The mill must keep at least one active owner");
  }

  public static String requireEmail(String email) {
    if (email == null || email.isBlank()) return null;
    String e = email.trim().toLowerCase();
    if (!e.matches("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}")) throw new AdminRuleViolation("'" + email.trim() + "' is not an email address");
    return e;
  }

  /** Indian mobile numbers: 10 digits starting 6-9, with or without +91 / 0. */
  public static String requireMobile(String phone) {
    if (phone == null || phone.isBlank()) return null;
    String p = phone.replaceAll("[\\s-]", "").replaceFirst("^(\\+91|91|0)(?=\\d{10}$)", "");
    if (!p.matches("[6-9]\\d{9}")) throw new AdminRuleViolation("'" + phone.trim() + "' is not a 10-digit Indian mobile number");
    return p;
  }
}
