package in.millos.app.items;

import in.millos.app.items.ItemService.ItemRequest;
import in.millos.app.items.ItemService.PresetRequest;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/items")
public class ItemController {
  private final ItemService s;
  public ItemController(ItemService s) { this.s = s; }

  @GetMapping public List<Map<String, Object>> items() { return s.items(); }

  @PutMapping @PreAuthorize("@perm.can('INVENTORY','APPROVE')")
  public Map<String, Object> save(@RequestBody ItemRequest r, Authentication who) { return s.save(r, who); }

  @PostMapping("/presets") @PreAuthorize("@perm.can('INVENTORY','APPROVE')")
  public Map<String, Object> preset(@RequestBody PresetRequest r, Authentication who) { return s.applyPreset(r, who); }
}
