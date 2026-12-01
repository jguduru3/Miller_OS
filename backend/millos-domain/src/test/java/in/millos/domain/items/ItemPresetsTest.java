package in.millos.domain.items;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ItemPresetsTest {
  @Test
  void basmatiGradesForAVarietyAndProcess() {
    List<ItemPresets.Preset> p = ItemPresets.basmati(" Pusa 1121 ", "golden_sella");
    assertEquals(10, p.size());
    assertEquals("PADDY-PUSA-1121", p.get(0).code());
    assertEquals("RICE-PUSA-1121-GSELLA-FULL", p.get(1).code());
    assertEquals("PUSA-1121 Golden Sella Dubar", p.get(3).name());
    assertEquals("100640", p.get(3).hsn());
    assertEquals("100630", p.get(1).hsn());
    assertTrue(p.stream().anyMatch(x -> x.code().equals("RICE-PUSA-1121-GSELLA-KANKI") && x.kind().equals("BROKEN")));
    assertEquals("RICE-1509-TIBAR", ItemPresets.basmati("1509", "RAW").get(2).code());
    assertThrows(IllegalArgumentException.class, () -> ItemPresets.basmati("1121", "BOILED"));
    assertThrows(IllegalArgumentException.class, () -> ItemPresets.basmati("", "RAW"));
  }

  @Test
  void nonBasmatiIsHeadRiceAndBroken() {
    assertEquals(List.of("PADDY-BPT5204", "RICE-HEAD-BPT5204", "RICE-BROKEN", "BRAN", "HUSK"),
        ItemPresets.nonBasmati("BPT5204").stream().map(ItemPresets.Preset::code).toList());
  }
}
