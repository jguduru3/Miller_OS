package in.millos.domain.gate;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * A stable weighbridge reading as signed by the mill's edge gateway. The browser only relays it: it cannot change
 * the weight without breaking the signature, and the nonce makes each reading usable once.
 * The desk asks the edge for the weight of one token, and the token is inside the signature, so a reading cannot be
 * moved to another vehicle.
 * Canonical form (shared with the edge and the database check): millos-wb-v1|device|token|kg|epochSecond|nonce
 */
public record WeighbridgeReading(String deviceId, String tokenRef, long kg, long epochSecond, String nonce) {
  public static final String VERSION = "millos-wb-v1";

  public WeighbridgeReading {
    if (deviceId == null || deviceId.isBlank() || deviceId.contains("|")) throw new GateRuleViolation("Weighbridge device id is missing or invalid");
    if (tokenRef == null || !tokenRef.matches("[A-Za-z0-9-]{1,64}")) throw new GateRuleViolation("Weighbridge reading is not tied to a token");
    if (kg <= 0) throw new GateRuleViolation("Weight must be positive");
    if (nonce == null || !nonce.matches("[A-Za-z0-9-]{8,64}")) throw new GateRuleViolation("Weighbridge reading nonce is missing or invalid");
  }

  public String canonical() { return VERSION + "|" + deviceId + "|" + tokenRef + "|" + kg + "|" + epochSecond + "|" + nonce; }

  /** Readings older (or further in the future) than maxSkewSeconds are refused, so a captured reading cannot be replayed later. */
  public void requireFresh(Instant now, long maxSkewSeconds) {
    if (Math.abs(now.getEpochSecond() - epochSecond) > maxSkewSeconds)
      throw new GateRuleViolation("Weighbridge reading is too old; capture it again from the indicator");
  }

  /** HMAC-SHA256 of the canonical form, lower-case hex. The edge signs with this; tests and tools verify with it. */
  public String sign(byte[] key) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(canonical().getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
