package in.millos.domain.admin;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Every mill setting the platform reads, with its type, limits and default. Values outside the limits are refused, so a
 * typo cannot switch off a control. Sensitive settings (those that loosen a control) need a written reason.
 */
public final class SettingsCatalog {
  public enum Type { NUMBER, BOOLEAN, CHOICE }

  public record Setting(String group, String key, Type type, BigDecimal min, BigDecimal max, List<String> choices, Object defaultValue, String label, boolean sensitive) {
    public String path() { return group + "." + key; }
  }

  private static final Map<String, Setting> ALL = new LinkedHashMap<>();
  private static void num(String g, String k, String min, String max, String def, String label, boolean sensitive) {
    ALL.put(g + "." + k, new Setting(g, k, Type.NUMBER, new BigDecimal(min), new BigDecimal(max), List.of(), new BigDecimal(def), label, sensitive));
  }
  private static void bool(String g, String k, boolean def, String label, boolean sensitive) {
    ALL.put(g + "." + k, new Setting(g, k, Type.BOOLEAN, null, null, List.of(), def, label, sensitive));
  }
  private static void choice(String g, String k, List<String> choices, String def, String label, boolean sensitive) {
    ALL.put(g + "." + k, new Setting(g, k, Type.CHOICE, null, null, choices, def, label, sensitive));
  }

  static {
    num("purchase", "moistureStandardPct", "10", "25", "17", "Moisture standard (%) before deduction", false);
    num("purchase", "moistureRejectPct", "12", "30", "21", "Moisture at which paddy is rejected (%)", false);
    num("purchase", "foreignMatterStandardPct", "0", "5", "1", "Foreign matter standard (%) before deduction", false);
    num("purchase", "bagWeightKg", "0", "2", "0.65", "Empty bag weight (kg)", false);
    num("purchase", "hamaliPerBag", "0", "50", "6", "Hamali per bag (₹)", false);
    choice("purchase", "hamaliBorneBy", List.of("MILL", "SELLER"), "MILL", "Who bears hamali", false);
    num("purchase", "brokerCommissionPct", "0", "5", "2.5", "Broker commission (%)", false);
    bool("weighbridge", "requireSignedReadings", true, "Accept only signed weighbridge readings", true);
    num("weighbridge", "maxReadingAgeSeconds", "60", "3600", "900", "Oldest weighbridge reading accepted (seconds)", true);
    num("production", "massBalanceTolerancePct", "0.1", "5", "1.0", "Mass balance tolerance when closing a lot (%)", true);
    num("inventory", "countApprovalPct", "0", "10", "0.5", "Stock count variance needing approval (%)", true);
    num("accounts", "paymentApprovalInr", "0", "10000000", "100000", "Payments above this need approval (₹)", true);
    choice("compliance", "mode", List.of("MANUAL", "TEST", "LIVE"), "MANUAL", "E-way bill and e-invoice mode", true);
    num("energy", "gridRatePerKwh", "0", "30", "7.5", "Grid energy charge (₹ per kWh)", false);
    num("energy", "demandChargePerKvaMonth", "0", "2000", "475", "Demand charge (₹ per kVA per month)", false);
    num("energy", "contractDemandKva", "0", "10000", "0", "Contract demand (kVA)", false);
    num("energy", "dieselPricePerLitre", "50", "200", "92", "Diesel price (₹ per litre)", false);
    num("energy", "targetKwhPerMt", "10", "150", "45", "Target energy use (kWh per tonne of paddy)", false);
    num("labour", "minimumWagePerDay", "0", "5000", "0", "Minimum wage per day (₹; 0 = not set)", true);
    bool("labour", "pfApplies", false, "Deduct Provident Fund (PF)", true);
    num("labour", "pfEmployeePct", "0", "12", "12", "PF: employee share (%)", true);
    num("labour", "pfEmployerPct", "0", "13", "12", "PF: employer share (%)", true);
    num("labour", "pfWageCeilingMonthly", "0", "100000", "15000", "PF: wage ceiling per month (₹)", true);
    bool("labour", "esiApplies", false, "Deduct Employees' State Insurance (ESI)", true);
    num("labour", "esiEmployeePct", "0", "5", "0.75", "ESI: employee share (%)", true);
    num("labour", "esiEmployerPct", "0", "10", "3.25", "ESI: employer share (%)", true);
    num("labour", "esiWageLimitMonthly", "0", "100000", "21000", "ESI: covers wages up to (₹ per month)", true);
    num("bank", "stockMarginPct", "0", "75", "25", "Bank margin on stock (%)", true);
    num("bank", "receivablesMarginPct", "0", "75", "40", "Bank margin on receivables (%)", true);
    num("bank", "receivableMaxAgeDays", "30", "180", "90", "Receivables counted for drawing power: up to (days old)", true);
    num("bank", "sanctionedLimitInr", "0", "10000000000", "0", "Sanctioned cash-credit limit (₹; 0 = not set)", true);
  }

  private SettingsCatalog() {}

  public static List<Setting> all() { return List.copyOf(ALL.values()); }
  public static Optional<Setting> find(String group, String key) { return Optional.ofNullable(ALL.get(group + "." + key)); }

  /** Parses and checks a value from the screen; returns it as the type the readers expect (BigDecimal, Boolean, String). */
  public static Object validate(Setting s, String raw) {
    String v = raw == null ? "" : raw.trim();
    return switch (s.type()) {
      case BOOLEAN -> {
        if (!v.equalsIgnoreCase("true") && !v.equalsIgnoreCase("false")) throw new AdminRuleViolation(s.label() + ": choose yes or no");
        yield Boolean.parseBoolean(v.toLowerCase());
      }
      case CHOICE -> {
        String c = v.toUpperCase();
        if (!s.choices().contains(c)) throw new AdminRuleViolation(s.label() + ": choose one of " + String.join(", ", s.choices()));
        yield c;
      }
      case NUMBER -> {
        BigDecimal n;
        try { n = new BigDecimal(v); } catch (NumberFormatException e) { throw new AdminRuleViolation(s.label() + ": enter a number"); }
        if (n.compareTo(s.min()) < 0 || n.compareTo(s.max()) > 0)
          throw new AdminRuleViolation(s.label() + " must be between " + s.min().toPlainString() + " and " + s.max().toPlainString());
        yield n.stripTrailingZeros().scale() < 0 ? n.setScale(0) : n.stripTrailingZeros();
      }
    };
  }

  /** Rules that span two settings: the reject level must stay above the deduction standard. */
  public static void requireConsistent(Map<String, Object> purchase) {
    Object std = purchase.get("moistureStandardPct"), rej = purchase.get("moistureRejectPct");
    BigDecimal s = std == null ? (BigDecimal) find("purchase", "moistureStandardPct").orElseThrow().defaultValue() : new BigDecimal(std.toString());
    BigDecimal r = rej == null ? (BigDecimal) find("purchase", "moistureRejectPct").orElseThrow().defaultValue() : new BigDecimal(rej.toString());
    if (r.compareTo(s) <= 0) throw new AdminRuleViolation("Moisture reject level (" + r.toPlainString() + "%) must be above the deduction standard (" + s.toPlainString() + "%)");
  }

  /** A sensitive change needs a reason of a few words; LIVE filing needs GSP credentials the mill has not configured. */
  public static void requireReason(Setting s, String reason) {
    if (s.sensitive() && (reason == null || reason.trim().length() < 10)) throw new AdminRuleViolation("Give the reason for changing \"" + s.label() + "\" (at least 10 characters)");
  }
}
