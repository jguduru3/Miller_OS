package in.millos.domain.admin;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdminRulesTest {
  private static SettingsCatalog.Setting s(String g, String k) { return SettingsCatalog.find(g, k).orElseThrow(); }

  @Test
  void settingsAreTypedAndBounded() {
    assertEquals(new BigDecimal("1.5"), SettingsCatalog.validate(s("production", "massBalanceTolerancePct"), " 1.50 "));
    assertEquals(new BigDecimal("150000"), SettingsCatalog.validate(s("accounts", "paymentApprovalInr"), "150000"));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.validate(s("production", "massBalanceTolerancePct"), "25"));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.validate(s("weighbridge", "maxReadingAgeSeconds"), "10"));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.validate(s("accounts", "paymentApprovalInr"), "one lakh"));
    assertEquals(Boolean.FALSE, SettingsCatalog.validate(s("weighbridge", "requireSignedReadings"), "FALSE"));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.validate(s("weighbridge", "requireSignedReadings"), "maybe"));
    assertEquals("TEST", SettingsCatalog.validate(s("compliance", "mode"), "test"));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.validate(s("compliance", "mode"), "OFF"));
    assertTrue(SettingsCatalog.find("purchase", "nonsense").isEmpty());
    assertEquals(31, SettingsCatalog.all().size());
  }

  @Test
  void looseningAControlNeedsAReason() {
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.requireReason(s("weighbridge", "requireSignedReadings"), "x"));
    SettingsCatalog.requireReason(s("weighbridge", "requireSignedReadings"), "Indicator board being replaced today");
    SettingsCatalog.requireReason(s("purchase", "hamaliPerBag"), null);
  }

  @Test
  void moistureRejectStaysAboveStandard() {
    SettingsCatalog.requireConsistent(Map.of("moistureStandardPct", new BigDecimal("17"), "moistureRejectPct", new BigDecimal("21")));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.requireConsistent(Map.of("moistureStandardPct", new BigDecimal("22"))));
    assertThrows(AdminRuleViolation.class, () -> SettingsCatalog.requireConsistent(Map.of("moistureRejectPct", new BigDecimal("17"))));
  }

  @Test
  void theMillAlwaysKeepsAnOwner() {
    UserAdmin.requireRoles(Set.of("ACCOUNTANT"));
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireRoles(Set.of()));
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireRoles(Set.of("PLATFORM_ADMIN")));
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireOwnersKept(true, true, false, 3), "own owner role");
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireOwnersKept(false, true, false, 0), "last owner");
    UserAdmin.requireOwnersKept(false, true, false, 1);
    UserAdmin.requireOwnersKept(true, false, false, 0);
  }

  @Test
  void contactsAreReal() {
    assertEquals("ravi@veerbasmati.in", UserAdmin.requireEmail(" Ravi@VeerBasmati.in "));
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireEmail("ravi@"));
    assertEquals("9848022338", UserAdmin.requireMobile("+91 98480 22338"));
    assertEquals("9848022338", UserAdmin.requireMobile("09848022338"));
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireMobile("12345"));
    assertThrows(AdminRuleViolation.class, () -> UserAdmin.requireMobile("5848022338"));
    assertNull(UserAdmin.requireMobile(""));
  }

  @Test
  void partyMaster() {
    PartyRules.require("FARMER", "Gurmeet Kaur");
    assertThrows(AdminRuleViolation.class, () -> PartyRules.require("CUSTOMER", "X Traders"));
    assertThrows(AdminRuleViolation.class, () -> PartyRules.require("FARMER", " "));
    assertEquals("ABCPK1234F", PartyRules.requirePan("abcpk1234f"));
    assertThrows(AdminRuleViolation.class, () -> PartyRules.requirePan("ABC1234"));
    assertThrows(AdminRuleViolation.class, () -> PartyRules.requireGstin("36AAB"));
  }
}
