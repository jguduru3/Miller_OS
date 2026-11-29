package in.millos.app.admin;

import in.millos.app.admin.AdminService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** The owner's controls: users and roles, mill settings, and the party master. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
  private final AdminService admin;
  public AdminController(AdminService admin) { this.admin = admin; }

  public record RolesBody(@NotNull Set<String> roles) {}
  public record ActiveBody(@NotNull Boolean active, String reason) {}

  @GetMapping("/users") @PreAuthorize("@perm.can('SETTINGS','VIEW')")
  public List<Map<String, Object>> users() { return admin.users(); }

  @PostMapping("/users") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> invite(@RequestBody InviteRequest b, Authentication who) { return admin.invite(b, who); }

  @PostMapping("/users/{id}/roles") @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> roles(@PathVariable UUID id, @Valid @RequestBody RolesBody b, Authentication who) { return admin.setRoles(id, b.roles(), who); }

  @PostMapping("/users/{id}/active") @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> active(@PathVariable UUID id, @Valid @RequestBody ActiveBody b, Authentication who) { return admin.setActive(id, b.active(), b.reason(), who); }

  @GetMapping("/settings") @PreAuthorize("@perm.can('SETTINGS','VIEW')")
  public List<Map<String, Object>> settings() { return admin.settings(); }

  @PostMapping("/settings/{group}/{key}") @PreAuthorize("@perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> setting(@PathVariable String group, @PathVariable String key, @RequestBody SettingRequest b, Authentication who) { return admin.setSetting(group, key, b, who); }

  @GetMapping("/parties") @PreAuthorize("@perm.can('PURCHASE','VIEW') or @perm.can('ACCOUNTS','VIEW') or @perm.can('SETTINGS','VIEW')")
  public List<Map<String, Object>> parties(@RequestParam(required = false) String kind) { return admin.parties(kind); }

  @PostMapping("/parties") @PreAuthorize("@perm.can('PURCHASE','CREATE') or @perm.can('ACCOUNTS','CREATE') or @perm.can('SETTINGS','APPROVE')")
  public Map<String, Object> saveParty(@RequestBody PartyRequest b, Authentication who) { return admin.saveParty(b, who); }
}
