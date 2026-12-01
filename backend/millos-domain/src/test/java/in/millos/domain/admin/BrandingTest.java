package in.millos.domain.admin;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class BrandingTest {
  @Test
  void colourMustCarryWhiteText() {
    assertEquals("#1c69d4", Branding.requireColor(" #1C69D4 "));   // the default blue
    assertEquals("#b45309", Branding.requireColor("#b45309"));     // dark amber
    assertNull(Branding.requireColor(""));
    assertThrows(AdminRuleViolation.class, () -> Branding.requireColor("#ffd400"), "yellow under white text");
    assertThrows(AdminRuleViolation.class, () -> Branding.requireColor("#F0A43A"), "light orange");
    assertThrows(AdminRuleViolation.class, () -> Branding.requireColor("red"));
    assertEquals(21.0, Branding.contrastWithWhite("#000000"), 0.01);
    assertEquals(1.0, Branding.contrastWithWhite("#ffffff"), 0.01);
  }

  @Test
  void tilesAreKnownAndOnce() {
    assertEquals(List.of("dispatchValue", "paddyMilled"), Branding.requireTiles(List.of("dispatchValue", "paddyMilled")));
    assertThrows(AdminRuleViolation.class, () -> Branding.requireTiles(List.of()));
    assertThrows(AdminRuleViolation.class, () -> Branding.requireTiles(List.of("paddyMilled", "paddyMilled")));
    assertThrows(AdminRuleViolation.class, () -> Branding.requireTiles(List.of("profit")));
    assertThrows(AdminRuleViolation.class, () -> Branding.requireName("A"));
  }
}
