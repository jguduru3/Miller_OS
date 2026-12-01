package in.millos.app.branding;

import in.millos.app.branding.BrandingService.BrandingRequest;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/branding")
public class BrandingController {
  private final BrandingService b;
  public BrandingController(BrandingService b) { this.b = b; }

  @GetMapping public Map<String, Object> get() { return b.get(); }

  @PutMapping @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> save(@RequestBody BrandingRequest r, Authentication who) { return b.save(r, who); }
}
