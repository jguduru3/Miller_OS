package in.millos.domain.sales;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Indian vehicle registration numbers, as written on an e-way bill: state code, RTO number, series, number
 * (PB 10 AB 4521, DL 1C 1234), or the Bharat series (22 BH 1234 AA). Anything else is refused.
 */
public final class VehicleNumber {
  private static final Pattern STATE = Pattern.compile("^([A-Z]{2})(\\d{1,2})([A-Z]{0,3})(\\d{1,4})$");
  private static final Pattern BHARAT = Pattern.compile("^(\\d{2})(BH)(\\d{4})([A-Z]{1,2})$");
  private VehicleNumber() {}

  public static String normalise(String raw) {
    if (raw == null) throw new SalesRuleViolation("Vehicle number is required");
    String s = raw.toUpperCase().replaceAll("[\\s.-]", "");
    Matcher b = BHARAT.matcher(s);
    if (b.matches()) return b.group(1) + " BH " + b.group(3) + " " + b.group(4);
    Matcher m = STATE.matcher(s);
    if (m.matches() && Integer.parseInt(m.group(4)) > 0)
      return m.group(1) + " " + m.group(2) + (m.group(3).isEmpty() ? "" : " " + m.group(3)) + " " + m.group(4);
    throw new SalesRuleViolation("'" + raw.trim() + "' is not a vehicle registration number (for example PB 10 AB 4521)");
  }
}
