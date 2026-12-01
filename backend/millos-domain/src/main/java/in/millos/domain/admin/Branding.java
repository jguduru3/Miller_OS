package in.millos.domain.admin;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * A mill's branding: the name shown on screen, its colour, and which dashboard tiles it sees in which order. The colour
 * carries white text (buttons, the active menu item), so it must reach WCAG AA contrast with white (4.5:1).
 */
public final class Branding {
  private Branding() {}

  public static final List<String> TILES = List.of("paddyMilled", "headRiceYield", "brokenInPack", "packedRice", "dispatchValue", "energyIntensity");

  /** Contrast ratio of a #rrggbb colour against white (1 to 21). */
  public static double contrastWithWhite(String hex) {
    int rgb = Integer.parseInt(hex.substring(1), 16);
    double l = 0.2126 * lin((rgb >> 16) & 255) + 0.7152 * lin((rgb >> 8) & 255) + 0.0722 * lin(rgb & 255);
    return 1.05 / (l + 0.05);
  }
  private static double lin(int c) { double s = c / 255.0; return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4); }

  public static String requireColor(String color) {
    if (color == null || color.isBlank()) return null;
    String c = color.trim().toLowerCase(Locale.ROOT);
    if (!c.matches("#[0-9a-f]{6}")) throw new AdminRuleViolation("Colour " + color.trim() + " is not a colour code like #1c69d4");
    double ratio = contrastWithWhite(c);
    if (ratio < 4.5) throw new AdminRuleViolation(String.format(Locale.ROOT,
        "White text on %s is hard to read (contrast %.1f:1, needs 4.5:1); choose a darker shade", c, ratio));
    return c;
  }

  public static String requireName(String name) {
    if (name == null || name.isBlank()) return null;
    String n = name.trim().replaceAll("\\s+", " ");
    if (n.length() < 2 || n.length() > 40) throw new AdminRuleViolation("The name on screen is 2 to 40 characters");
    return n;
  }

  public static List<String> requireTiles(List<String> tiles) {
    if (tiles == null) return null;
    if (tiles.isEmpty()) throw new AdminRuleViolation("Keep at least one dashboard tile");
    if (new HashSet<>(tiles).size() != tiles.size()) throw new AdminRuleViolation("A dashboard tile is listed twice");
    for (String t : tiles) if (!TILES.contains(t)) throw new AdminRuleViolation("Unknown dashboard tile " + t);
    return List.copyOf(tiles);
  }
}
