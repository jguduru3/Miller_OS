package in.millos.app.dev;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** LOCAL ONLY. Replaces Google Identity Platform with a shared-secret (HS256) token issuer for development. */
@Configuration
@Profile("local")
public class DevAuthConfig {
  @Bean
  SecretKey devJwtKey(@Value("${millos.dev.jwt-secret}") String secret) {
    if (secret.length() < 32) throw new IllegalStateException("millos.dev.jwt-secret must be at least 32 characters");
    return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtDecoder jwtDecoder(SecretKey devJwtKey) { return NimbusJwtDecoder.withSecretKey(devJwtKey).macAlgorithm(MacAlgorithm.HS256).build(); }

  @Bean
  JwtEncoder jwtEncoder(SecretKey devJwtKey) { return new NimbusJwtEncoder(new ImmutableSecret<SecurityContext>(devJwtKey)); }
}
