package in.millos.domain.admin;

import java.util.Set;

/** Party master for sellers and service providers. Customers are kept in Sales. */
public final class PartyRules {
  public static final Set<String> KINDS = Set.of("FARMER", "BROKER", "TRADER", "SUPPLIER", "TRANSPORTER", "AGENCY");
  private PartyRules() {}

  public static void require(String kind, String name) {
    if (kind == null || !KINDS.contains(kind)) throw new AdminRuleViolation("Party type must be one of FARMER, BROKER, TRADER, SUPPLIER, TRANSPORTER, AGENCY");
    if (name == null || name.trim().length() < 2) throw new AdminRuleViolation("Name is required");
  }

  public static String requirePan(String pan) {
    if (pan == null || pan.isBlank()) return null;
    String p = pan.trim().toUpperCase();
    if (!p.matches("[A-Z]{5}\\d{4}[A-Z]")) throw new AdminRuleViolation("PAN has 10 characters, for example ABCPK1234F");
    return p;
  }

  public static String requireGstin(String gstin) {
    if (gstin == null || gstin.isBlank()) return null;
    String g = gstin.trim().toUpperCase();
    if (!g.matches("\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]")) throw new AdminRuleViolation("GSTIN must be 15 characters, for example 36AABCS1234K1Z5");
    return g;
  }
}
