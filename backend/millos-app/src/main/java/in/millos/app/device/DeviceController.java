package in.millos.app.device;

import in.millos.app.audit.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Weighbridge edge gateways. Registering (or re-keying) returns the HMAC key exactly once: put it in the gateway's
 * DEVICE_KEY. The key is generated and kept inside the database; the API itself can never read it back.
 */
@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {
  private final JdbcClient jdbc;
  private final AuditService audit;

  public DeviceController(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public record RegisterRequest(@NotNull UUID plantId, @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{1,32}") String code) {}
  public record Registered(String code, String deviceKey, String note) {}

  @PostMapping("/weighbridges") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('SETTINGS','APPROVE')") @Transactional
  public Registered register(@Valid @RequestBody RegisterRequest r, Authentication who) {
    String key = jdbc.sql("select device_register(?, ?)").params(r.plantId(), r.code()).query(String.class).single();
    audit.record(who.getName(), "device.weighbridge.register", r.code(), null, "key issued", null);
    return new Registered(r.code(), key, "Shown once. Set it as DEVICE_KEY on the edge gateway; registering again issues a new key and the old one stops working.");
  }

  @PostMapping("/weighbridges/{code}/revoke") @PreAuthorize("@perm.can('SETTINGS','APPROVE')") @Transactional
  public Map<String, Object> revoke(@PathVariable String code, @RequestBody Map<String, String> body, Authentication who) {
    String reason = body == null ? null : body.get("reason");
    if (reason == null || reason.isBlank()) throw new IllegalArgumentException("A reason is required to revoke a weighbridge key");
    boolean done = Boolean.TRUE.equals(jdbc.sql("select coalesce(device_revoke(?), false)").param(code).query(Boolean.class).single());
    if (!done) throw new IllegalArgumentException("No active key for weighbridge " + code);
    audit.record(who.getName(), "device.weighbridge.revoke", code, "active", "revoked", reason);
    return Map.of("code", code, "revoked", true);
  }

  @GetMapping @PreAuthorize("@perm.can('SETTINGS','VIEW') or @perm.can('GATE','VIEW')") @Transactional(readOnly = true)
  public List<Map<String, Object>> list() {
    return jdbc.sql("select d.code, d.kind, p.code as plant, d.last_seen_at as \"lastSeenAt\", not device_is_active(d.code) as revoked from device d join plant p on p.id = d.plant_id order by d.code").query().listOfRows();
  }
}
