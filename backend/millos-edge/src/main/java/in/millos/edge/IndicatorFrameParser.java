package in.millos.edge;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses continuous-output frames from weighbridge indicators. Supports the common
 * "ST|US,GS|NT|TR,+0028420kg" layout and plain numeric streams. Unknown frames are ignored, never guessed.
 */
public final class IndicatorFrameParser {
  private static final Pattern FLAGGED = Pattern.compile("^\\s*(ST|US|OL)\\s*,\\s*(GS|NT|TR)\\s*,\\s*([+-]?\\d{1,9})\\s*kg\\s*$", Pattern.CASE_INSENSITIVE);
  private static final Pattern PLAIN = Pattern.compile("^\\s*([+-]?\\d{1,9})\\s*$");

  public Optional<Reading> parse(String frame) {
    if (frame == null) return Optional.empty();
    Matcher m = FLAGGED.matcher(frame);
    if (m.matches()) {
      if ("OL".equalsIgnoreCase(m.group(1))) return Optional.empty();
      return Optional.of(new Reading(Long.parseLong(m.group(3)), "ST".equalsIgnoreCase(m.group(1))));
    }
    m = PLAIN.matcher(frame);
    if (m.matches()) return Optional.of(new Reading(Long.parseLong(m.group(1)), null));
    return Optional.empty();
  }
}
