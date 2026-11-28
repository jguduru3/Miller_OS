package in.millos.domain.access;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class AccessPolicyTest {
  private final AccessPolicy policy = AccessPolicy.defaults();
  private static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

  @Test
  void weighbridgeOperatorCanRecordWeighmentsButNotApprovePurchases() {
    Principal p = new Principal("u1", "t1", Set.of("WEIGHBRIDGE_OPERATOR"));
    assertTrue(policy.allows(p, Module.GATE, Action.CREATE, NOW));
    assertFalse(policy.allows(p, Module.PURCHASE, Action.APPROVE, NOW));
  }

  @Test
  void charteredAccountantIsReadOnlyOnFinance() {
    Principal p = new Principal("ca", "t1", Set.of("CA"));
    assertTrue(policy.allows(p, Module.ACCOUNTS, Action.VIEW, NOW));
    assertTrue(policy.allows(p, Module.ACCOUNTS, Action.EXPORT, NOW));
    assertFalse(policy.allows(p, Module.ACCOUNTS, Action.EDIT, NOW));
    assertFalse(policy.allows(p, Module.GATE, Action.VIEW, NOW));
  }

  @Test
  void ownerCanDoEverythingInTheirTenant() {
    Principal p = new Principal("o", "t1", Set.of("OWNER"));
    for (Module m : Module.values()) if (m != Module.PLATFORM) for (Action a : Action.values()) assertTrue(policy.allows(p, m, a, NOW), m + " " + a);
    assertFalse(policy.allows(p, Module.PLATFORM, Action.VIEW, NOW));
  }

  @Test
  void platformSupportNeedsAnUnexpiredConsentGrant() {
    Principal p = new Principal("s", "t1", Set.of("PLATFORM_SUPPORT"));
    assertFalse(policy.allows(p, Module.INVENTORY, Action.VIEW, NOW));
    Principal granted = p.withConsent(new ConsentGrant("t1", NOW.plusSeconds(7200)));
    assertTrue(policy.allows(granted, Module.INVENTORY, Action.VIEW, NOW));
    assertFalse(policy.allows(granted, Module.INVENTORY, Action.EDIT, NOW), "support is read-only");
    assertFalse(policy.allows(granted, Module.INVENTORY, Action.VIEW, NOW.plusSeconds(7201)));
  }

  @Test
  void qcLabCanSeeTheGateQueueAndRecordQualityButNotOpenTokens() {
    Principal p = new Principal("lab", "t1", Set.of("QC_MANAGER"));
    assertTrue(policy.allows(p, Module.GATE, Action.VIEW, NOW));
    assertTrue(policy.allows(p, Module.QC, Action.CREATE, NOW));
    assertFalse(policy.allows(p, Module.GATE, Action.CREATE, NOW));
  }
}
