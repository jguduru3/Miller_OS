package in.millos.app.gate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.domain.purchase.HamaliBorneBy;
import in.millos.domain.purchase.PurchaseSettings;
import java.math.BigDecimal;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads the mill's purchase rules from tenant_setting('purchase'); falls back to documented defaults. */
@Component
public class PurchaseSettingsProvider {
  static final PurchaseSettings DEFAULTS = new PurchaseSettings(new BigDecimal("17"), new BigDecimal("21"), BigDecimal.ONE,
      new BigDecimal("0.65"), new BigDecimal("6"), HamaliBorneBy.MILL, new BigDecimal("2.5"));
  private final JdbcClient jdbc;
  private final ObjectMapper json;

  public PurchaseSettingsProvider(JdbcClient jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

  public PurchaseSettings current() {
    return jdbc.sql("select value::text from tenant_setting where key = 'purchase'").query(String.class).optional().map(this::parse).orElse(DEFAULTS);
  }

  private PurchaseSettings parse(String raw) {
    try {
      JsonNode n = json.readTree(raw);
      return new PurchaseSettings(dec(n, "moistureStandardPct", DEFAULTS.moistureStandardPct()), dec(n, "moistureRejectPct", DEFAULTS.moistureRejectPct()),
          dec(n, "foreignMatterStandardPct", DEFAULTS.foreignMatterStandardPct()), dec(n, "bagWeightKg", DEFAULTS.bagWeightKg()),
          dec(n, "hamaliPerBag", DEFAULTS.hamaliPerBag()), n.hasNonNull("hamaliBorneBy") ? HamaliBorneBy.valueOf(n.get("hamaliBorneBy").asText()) : DEFAULTS.hamaliBorneBy(),
          dec(n, "brokerCommissionPct", DEFAULTS.brokerCommissionPct()));
    } catch (Exception e) {
      throw new IllegalStateException("Invalid purchase settings", e);
    }
  }

  private static BigDecimal dec(JsonNode n, String f, BigDecimal d) { return n.hasNonNull(f) ? new BigDecimal(n.get(f).asText()) : d; }
}
