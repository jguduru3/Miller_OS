package in.millos.edge;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class ReadingSignerTest {
  static final String TOK = "7f3c2a10-0000-4000-8000-000000001025";
  final ReadingSigner signer = new ReadingSigner("WB-1", "dev-weighbridge-key-WB-1-0123456789abcdef".getBytes(StandardCharsets.UTF_8));

  @Test
  void matchesTheSharedVectorUsedByTheDomainAndTheDatabase() {
    assertEquals("6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5", signer.sign(TOK, 28420, 1764396000L, "n0nce-0001").signature());
  }

  @Test
  void everySignatureGetsAFreshNonce() {
    var a = signer.sign(TOK, 28420, 1764396000L);
    var b = signer.sign(TOK, 28420, 1764396000L);
    assertNotEquals(a.nonce(), b.nonce());
    assertNotEquals(a.signature(), b.signature());
    assertEquals(24, a.nonce().length());
  }

  @Test
  void refusesUnsignableInput() {
    assertThrows(IllegalArgumentException.class, () -> signer.sign(null, 28420, 0));
    assertThrows(IllegalArgumentException.class, () -> signer.sign("a b", 28420, 0));
    assertThrows(IllegalArgumentException.class, () -> signer.sign(TOK, 0, 0));
    assertThrows(IllegalArgumentException.class, () -> new ReadingSigner("WB|1", new byte[32]));
    assertThrows(IllegalArgumentException.class, () -> new ReadingSigner("WB-1", new byte[4]));
  }

  @Test
  void hexKeysFromRegistrationAreDecoded() {
    assertEquals(32, ReadingSigner.keyFrom("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff").length);
    assertEquals(9, ReadingSigner.keyFrom("passphrase".substring(0, 9)).length);
  }

  @Test
  void jsonCarriesEverythingTheApiNeeds() {
    String j = signer.sign(TOK, 28420, 1764396000L, "n0nce-0001").toJson();
    assertTrue(j.contains("\"device\":\"WB-1\"") && j.contains("\"token\":\"" + TOK + "\"") && j.contains("\"kg\":28420")
        && j.contains("\"signedAt\":1764396000") && j.contains("\"nonce\":\"n0nce-0001\"") && j.contains("\"signature\":\"6532"));
  }
}
