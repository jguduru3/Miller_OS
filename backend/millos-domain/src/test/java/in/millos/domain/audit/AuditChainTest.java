package in.millos.domain.audit;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AuditChainTest {
  private static final Instant T = Instant.parse("2026-11-28T08:53:00Z");

  @Test
  void chainVerifiesWhenUntouched() {
    AuditChain c = new AuditChain("t1");
    c.append("op04", "weighment.gross", "Token 1021", "32450", "32720", "Indicator reset", T);
    c.append("neha", "bill.generate", "PB-2318", null, "869590.80", null, T);
    c.append("owner", "credit.raise", "Metro", "1.5Cr", "2Cr", "Approved", T);
    assertEquals(-1, AuditChain.firstBrokenLink(c.entries()));
  }

  @Test
  void editingAnyEntryBreaksTheChainAtThatEntry() {
    AuditChain c = new AuditChain("t1");
    c.append("op04", "weighment.gross", "Token 1021", "32450", "32720", "Indicator reset", T);
    c.append("neha", "bill.generate", "PB-2318", null, "869590.80", null, T);
    c.append("owner", "credit.raise", "Metro", "1.5Cr", "2Cr", "Approved", T);
    List<AuditEntry> tampered = new ArrayList<>(c.entries());
    AuditEntry e = tampered.get(1);
    tampered.set(1, new AuditEntry(e.sequence(), e.tenantId(), e.actor(), e.action(), e.reference(), e.before(), "1.00", e.reason(), e.at(), e.previousHash(), e.hash()));
    assertEquals(1, AuditChain.firstBrokenLink(tampered));
  }

  @Test
  void criticalActionsRequireAReason() {
    AuditChain c = new AuditChain("t1");
    assertThrows(IllegalArgumentException.class, () -> c.append("op04", "weighment.manual", "Token 1021", null, "34800", "", T));
  }
}
