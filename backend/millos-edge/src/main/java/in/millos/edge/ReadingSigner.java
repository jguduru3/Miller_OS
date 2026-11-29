package in.millos.edge;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs a stable reading for one gate token with this weighbridge's key, so the desk browser can relay it but not
 * change it. Canonical form must match in.millos.domain.gate.WeighbridgeReading and weighment_signature_ok() in the
 * database: millos-wb-v1|device|token|kg|epochSecond|nonce. Pinned by the shared test vector.
 */
public final class ReadingSigner {
  private static final SecureRandom RANDOM = new SecureRandom();
  private final String deviceId;
  private final byte[] key;

  public ReadingSigner(String deviceId, byte[] key) {
    if (deviceId == null || !deviceId.matches("[A-Za-z0-9-]{1,32}")) throw new IllegalArgumentException("DEVICE_ID must be 1-32 letters, digits or dashes");
    if (key == null || key.length < 16) throw new IllegalArgumentException("DEVICE_KEY must be at least 16 bytes");
    this.deviceId = deviceId; this.key = key.clone();
  }

  /** Key from DEVICE_KEY: the hex string printed at registration, or (local development only) a plain passphrase. */
  public static byte[] keyFrom(String configured) {
    if (configured.matches("(?i)[0-9a-f]{64}")) return HexFormat.of().parseHex(configured);
    return configured.getBytes(StandardCharsets.UTF_8);
  }

  public record Signed(String device, String token, long kg, long epochSecond, String nonce, String signature) {
    public String toJson() {
      return "{\"device\":\"" + device + "\",\"token\":\"" + token + "\",\"kg\":" + kg + ",\"signedAt\":" + epochSecond
          + ",\"nonce\":\"" + nonce + "\",\"signature\":\"" + signature + "\"}";
    }
  }

  public static String canonical(String device, String token, long kg, long epochSecond, String nonce) {
    return "millos-wb-v1|" + device + "|" + token + "|" + kg + "|" + epochSecond + "|" + nonce;
  }

  public Signed sign(String token, long kg, long epochSecond, String nonce) {
    if (token == null || !token.matches("[A-Za-z0-9-]{1,64}")) throw new IllegalArgumentException("token must be 1-64 letters, digits or dashes");
    if (kg <= 0) throw new IllegalArgumentException("only a positive stable weight can be signed");
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      String sig = HexFormat.of().formatHex(mac.doFinal(canonical(deviceId, token, kg, epochSecond, nonce).getBytes(StandardCharsets.UTF_8)));
      return new Signed(deviceId, token, kg, epochSecond, nonce, sig);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public Signed sign(String token, long kg, long epochSecond) {
    byte[] n = new byte[12];
    RANDOM.nextBytes(n);
    return sign(token, kg, epochSecond, HexFormat.of().formatHex(n));
  }
}
