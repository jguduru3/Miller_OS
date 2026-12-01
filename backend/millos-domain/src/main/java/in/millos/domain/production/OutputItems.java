package in.millos.domain.production;

import in.millos.domain.yield.Fraction;
import java.util.Optional;

/**
 * Which stock item a produced fraction becomes. Head rice keeps its variety; custody (government) output stays custody
 * stock so it is never sold or valued as the mill's own. Moisture loss is not stock.
 */
public final class OutputItems {
  private OutputItems() {}

  public static Optional<String> itemFor(Fraction f, String variety, boolean custody) {
    String v = variety == null || variety.isBlank() ? "UNSPECIFIED" : variety.trim().toUpperCase().replaceAll("\\s+", "-");
    String item = switch (f) {
      case HEAD_RICE -> "RICE-HEAD-" + v;
      case BROKEN -> "RICE-BROKEN";
      case REJECTION -> "RICE-REJECTION";
      case BRAN -> "BRAN";
      case HUSK -> "HUSK";
      case OTHER -> "OTHER";
      case MOISTURE_LOSS -> null;
    };
    if (item == null) return Optional.empty();
    return Optional.of(custody ? "CUSTODY-" + item : item);
  }

  /** Material from a custody item (CMR or job work) makes the lot a custody lot. */
  public static boolean isCustodyItem(String item) { return item != null && item.toUpperCase().startsWith("CUSTODY-"); }

  /**
   * Whether a catalogue item of this kind can record this fraction: head rice as full grain (RICE), broken and
   * rejection as a broken grade (BROKEN), bran and husk as by-products, anything as OTHER only for OTHER.
   */
  public static boolean fits(Fraction f, String kind) {
    if (kind == null) return false;
    return switch (f) {
      case HEAD_RICE -> kind.equals("RICE");
      case BROKEN, REJECTION -> kind.equals("BROKEN");
      case BRAN, HUSK -> kind.equals("BYPRODUCT");
      default -> kind.equals("OTHER") || kind.equals("BYPRODUCT");
    };
  }
}
