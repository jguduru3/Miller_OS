package in.millos.domain.items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Standard items for a variety, so a mill does not type its catalogue: paddy, full grain, the basmati broken grades as the
 * trade names them, bran and husk, with HSN codes. Grade length bands are typical and differ by buyer and region; they are
 * defaults the mill edits. HSN codes are at 4-6 digits; confirm the 8-digit code with the mill's accountant.
 */
public final class ItemPresets {
  private ItemPresets() {}

  public record Preset(String code, String name, String kind, String variety, String grade, String lengthBand, String hsn) {}

  /** RAW (white), STEAM, GOLDEN_SELLA and WHITE_SELLA (parboiled), as basmati is processed and sold. */
  public static final List<String> PROCESSES = List.of("RAW", "STEAM", "GOLDEN_SELLA", "WHITE_SELLA");
  private static final String[][] BASMATI_GRADES = {
      {"FULL", "Full grain", "RICE", "whole grain"},
      {"TIBAR", "Tibar", "BROKEN", "about 3/4 of a grain"},
      {"DUBAR", "Dubar", "BROKEN", "about 1/2 to 3/4 of a grain"},
      {"MINI-DUBAR", "Mini Dubar", "BROKEN", "about 1/2 of a grain"},
      {"SUPER-MONGRA", "Super Mongra", "BROKEN", "about 1/3 to 1/2 of a grain"},
      {"MONGRA", "Mongra", "BROKEN", "about 1/4 to 1/3 of a grain"},
      {"KANKI", "Kanki (tips)", "BROKEN", "under 1/4 of a grain"}};

  static String variety(String v) {
    String s = v == null ? "" : v.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("^-|-$", "");
    if (!s.matches("[A-Z0-9][A-Z0-9-]{1,15}")) throw new IllegalArgumentException("Variety: letters and digits, for example 1121 or PUSA-1509");
    return s;
  }

  static String processLabel(String p) {
    return switch (p) { case "RAW" -> "Raw"; case "STEAM" -> "Steam"; case "GOLDEN_SELLA" -> "Golden Sella"; case "WHITE_SELLA" -> "White Sella"; default -> p; };
  }

  public static List<Preset> basmati(String varietyName, String process) {
    String v = variety(varietyName), p = process == null ? "RAW" : process.trim().toUpperCase(Locale.ROOT);
    if (!PROCESSES.contains(p)) throw new IllegalArgumentException("Process is RAW, STEAM, GOLDEN_SELLA or WHITE_SELLA");
    String tag = switch (p) { case "RAW" -> ""; case "STEAM" -> "STEAM-"; case "GOLDEN_SELLA" -> "GSELLA-"; default -> "WSELLA-"; };
    List<Preset> out = new ArrayList<>();
    out.add(new Preset("PADDY-" + v, v + " paddy", "PADDY", v, null, null, "100610"));
    for (String[] g : BASMATI_GRADES)
      out.add(new Preset("RICE-" + v + "-" + tag + g[0], v + " " + processLabel(p) + " " + g[1], g[2], v, g[1], g[3], g[2].equals("RICE") ? "100630" : "100640"));
    out.add(new Preset("BRAN", "Rice bran", "BYPRODUCT", null, null, null, "2302"));
    out.add(new Preset("HUSK", "Rice husk", "BYPRODUCT", null, null, null, "1213"));
    return out;
  }

  /** Non-basmati (for example BPT 5204, Sona Masuri, IR-64): head rice and one broken grade, which is how they trade. */
  public static List<Preset> nonBasmati(String varietyName) {
    String v = variety(varietyName);
    return List.of(new Preset("PADDY-" + v, v + " paddy", "PADDY", v, null, null, "100610"),
        new Preset("RICE-HEAD-" + v, v + " head rice", "RICE", v, "Head rice", "whole grain", "100630"),
        new Preset("RICE-BROKEN", "Broken rice", "BROKEN", null, "Broken", "under 3/4 of a grain", "100640"),
        new Preset("BRAN", "Rice bran", "BYPRODUCT", null, null, null, "2302"),
        new Preset("HUSK", "Rice husk", "BYPRODUCT", null, null, null, "1213"));
  }
}
