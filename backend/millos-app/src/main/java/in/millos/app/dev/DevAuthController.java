package in.millos.app.dev;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.*;

/** LOCAL ONLY. Pick a mill and a role, get a token with the same claims Identity Platform will issue in production. */
@RestController
@RequestMapping("/dev")
@Profile("local")
public class DevAuthController {
  static final Set<String> ROLES = Set.of("OWNER", "MILL_MANAGER", "PURCHASE_MANAGER", "PRODUCTION_MANAGER", "QC_MANAGER", "STORE_MANAGER",
      "WEIGHBRIDGE_OPERATOR", "GATE_WATCHMAN", "ACCOUNTANT", "CA", "MAINTENANCE", "SALES", "PLATFORM_ADMIN");
  private final JdbcClient platform;
  private final JwtEncoder encoder;

  public DevAuthController(@Qualifier("platformJdbc") JdbcClient platform, JwtEncoder encoder) { this.platform = platform; this.encoder = encoder; }

  public record LoginRequest(@NotBlank String millCode, @NotBlank String role, String user) {}

  @GetMapping("/mills")
  public List<Map<String, Object>> mills() { return platform.sql("select code, name from tenant order by code").query().listOfRows(); }

  @PostMapping("/login")
  public Map<String, Object> login(@Valid @RequestBody LoginRequest r) {
    if (!ROLES.contains(r.role())) throw new IllegalArgumentException("Unknown role " + r.role());
    UUID tenant = platform.sql("select id from tenant where code = ?").param(r.millCode()).query(UUID.class).optional()
        .orElseThrow(() -> new IllegalArgumentException("No mill with code " + r.millCode()));
    String user = r.user() == null || r.user().isBlank() ? r.role().toLowerCase() + "@" + r.millCode().toLowerCase() : r.user();
    Instant now = Instant.now();
    JwtClaimsSet claims = JwtClaimsSet.builder().issuer("millos-local").subject(user).issuedAt(now).expiresAt(now.plus(Duration.ofHours(12)))
        .claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(r.role())).build();
    String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    return Map.of("token", token, "user", user, "role", r.role(), "millCode", r.millCode());
  }
}
