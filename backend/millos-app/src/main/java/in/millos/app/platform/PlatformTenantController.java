package in.millos.app.platform;

import in.millos.app.platform.PlatformService.ChangeRequest;
import in.millos.app.platform.PlatformService.OnboardRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** The platform team's API (/platform/** is for PLATFORM_ADMIN only, see SecurityConfig). */
@RestController
@RequestMapping("/platform/tenants")
public class PlatformTenantController {
  private final PlatformService p;
  public PlatformTenantController(PlatformService p) { this.p = p; }

  @GetMapping public List<Map<String, Object>> list() { return p.mills(); }

  @PostMapping @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> onboard(@RequestBody OnboardRequest r, Authentication who) { return p.onboard(r, who.getName()); }

  @PatchMapping("/{id}") public Map<String, Object> change(@PathVariable UUID id, @RequestBody ChangeRequest r) { return p.change(id, r); }
}
