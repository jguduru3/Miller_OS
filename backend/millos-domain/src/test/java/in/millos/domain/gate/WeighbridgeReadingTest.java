package in.millos.domain.gate;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class WeighbridgeReadingTest {
  static final String TOK = "7f3c2a10-0000-4000-8000-000000001025";
  static final byte[] KEY = "dev-weighbridge-key-WB-1-0123456789abcdef".getBytes(StandardCharsets.UTF_8);

  @Test
  void canonicalFormIsStable() {
    WeighbridgeReading r = new WeighbridgeReading("WB-1", TOK, 28420, 1764396000L, "n0nce-0001");
    assertEquals("millos-wb-v1|WB-1|" + TOK + "|28420|1764396000|n0nce-0001", r.canonical());
  }

  @Test
  void signatureIsHmacSha256HexAndChangesWithTheWeight() {
    WeighbridgeReading r = new WeighbridgeReading("WB-1", TOK, 28420, 1764396000L, "n0nce-0001");
    String sig = r.sign(KEY);
    assertEquals(64, sig.length());
    assertEquals(sig, new WeighbridgeReading("WB-1", TOK, 28420, 1764396000L, "n0nce-0001").sign(KEY));
    assertNotEquals(sig, new WeighbridgeReading("WB-1", TOK, 28430, 1764396000L, "n0nce-0001").sign(KEY));
    // Known vector, shared with the edge gateway test and the database test.
    assertEquals("6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5", sig);
  }

  @Test
  void theTokenIsPartOfTheSignature() {
    String a = new WeighbridgeReading("WB-1", TOK, 28420, 1764396000L, "n0nce-0001").sign(KEY);
    String b = new WeighbridgeReading("WB-1", "7f3c2a10-0000-4000-8000-000000001026", 28420, 1764396000L, "n0nce-0001").sign(KEY);
    assertNotEquals(a, b);
    assertThrows(GateRuleViolation.class, () -> new WeighbridgeReading("WB-1", null, 1, 0, "n0nce-0001"));
  }

  @Test
  void staleReadingsAreRefused() {
    WeighbridgeReading r = new WeighbridgeReading("WB-1", TOK, 28420, 1764396000L, "n0nce-0001");
    r.requireFresh(Instant.ofEpochSecond(1764396000L + 60), 120);
    assertThrows(GateRuleViolation.class, () -> r.requireFresh(Instant.ofEpochSecond(1764396000L + 121), 120));
    assertThrows(GateRuleViolation.class, () -> r.requireFresh(Instant.ofEpochSecond(1764396000L - 121), 120));
  }

  @Test
  void malformedReadingsAreRefused() {
    assertThrows(GateRuleViolation.class, () -> new WeighbridgeReading("WB|1", TOK, 1, 0, "n0nce-0001"));
    assertThrows(GateRuleViolation.class, () -> new WeighbridgeReading("WB-1", TOK, 0, 0, "n0nce-0001"));
    assertThrows(GateRuleViolation.class, () -> new WeighbridgeReading("WB-1", TOK, 1, 0, "short"));
    assertThrows(GateRuleViolation.class, () -> new WeighbridgeReading("WB-1", TOK, 1, 0, "bad nonce with spaces"));
  }
}
