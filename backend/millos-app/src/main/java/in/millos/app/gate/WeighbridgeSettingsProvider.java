package in.millos.app.gate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Mill setting 'weighbridge': {"requireSignedReadings": true, "maxReadingAgeSeconds": 900}. Missing means signed readings are required. */
@Component
public class WeighbridgeSettingsProvider {
  public record Settings(boolean requireSignedReadings, long maxReadingAgeSeconds) {}
  static final Settings DEFAULTS = new Settings(true, 900);
  private final JdbcClient jdbc;
  private final ObjectMapper json;

  public WeighbridgeSettingsProvider(JdbcClient jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

  public Settings current() {
    return jdbc.sql("select value::text from tenant_setting where key = 'weighbridge'").query(String.class).optional().map(this::parse).orElse(DEFAULTS);
  }

  public boolean requireSignedReadings() { return current().requireSignedReadings(); }
  public long maxReadingAgeSeconds() { return current().maxReadingAgeSeconds(); }

  private Settings parse(String raw) {
    try {
      JsonNode n = json.readTree(raw);
      return new Settings(n.hasNonNull("requireSignedReadings") ? n.get("requireSignedReadings").asBoolean() : DEFAULTS.requireSignedReadings(),
          n.hasNonNull("maxReadingAgeSeconds") ? n.get("maxReadingAgeSeconds").asLong() : DEFAULTS.maxReadingAgeSeconds());
    } catch (Exception e) {
      throw new IllegalStateException("Invalid weighbridge settings", e);
    }
  }
}
