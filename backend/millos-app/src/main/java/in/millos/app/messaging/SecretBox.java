package in.millos.app.messaging;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts mills' provider API keys: AES-256-GCM with a random 12-byte nonce per encryption (nonce || ciphertext+tag).
 * The 32-byte server key comes from MILLOS_SECRETS_KEY (base64), kept in the secret manager, never in the database.
 */
@Component
public class SecretBox {
  private static final SecureRandom RANDOM = new SecureRandom();
  private final byte[] key;

  public SecretBox(@Value("${millos.secrets.key:}") String base64Key) {
    byte[] k = null;
    if (base64Key != null && !base64Key.isBlank()) {
      k = Base64.getDecoder().decode(base64Key.trim());
      if (k.length != 32) throw new IllegalStateException("MILLOS_SECRETS_KEY must be 32 bytes, base64-encoded");
    }
    this.key = k;
  }

  public boolean ready() { return key != null; }

  public byte[] seal(String plain) {
    if (key == null) throw new IllegalStateException("This server is not set up to keep API keys (MILLOS_SECRETS_KEY is not set)");
    try {
      byte[] nonce = new byte[12]; RANDOM.nextBytes(nonce);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
      byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
      return ByteBuffer.allocate(12 + ct.length).put(nonce).put(ct).array();
    } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException("Could not encrypt the key", e); }
  }

  public String open(byte[] sealed) {
    if (key == null) throw new IllegalStateException("This server is not set up to keep API keys (MILLOS_SECRETS_KEY is not set)");
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, sealed, 0, 12));
      return new String(c.doFinal(sealed, 12, sealed.length - 12), StandardCharsets.UTF_8);
    } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException("The stored key cannot be read with this server's key", e); }
  }
}
