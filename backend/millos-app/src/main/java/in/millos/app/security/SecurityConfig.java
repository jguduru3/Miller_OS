package in.millos.app.security;

import in.millos.app.tenancy.TenantResolutionFilter;
import java.util.Collection;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/** Stateless JWT (Google Identity Platform) resource server. Roles come from the millos_roles claim. */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  public static final String ROLES_CLAIM = "millos_roles";

  @Bean
  SecurityFilterChain api(HttpSecurity http, @org.springframework.beans.factory.annotation.Qualifier("platformJdbc") org.springframework.jdbc.core.simple.JdbcClient platform,
                         JwtAuthenticationConverter jwtConverter) throws Exception {
    TenantResolutionFilter tenants = new TenantResolutionFilter();
    http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a
            .requestMatchers("/actuator/health/**", "/actuator/info", "/dev/**").permitAll()
            .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
            .requestMatchers("/platform/**").hasRole("PLATFORM_ADMIN")
            .requestMatchers("/actuator/prometheus").hasRole("PLATFORM_ADMIN") // metrics span all mills
            .anyRequest().authenticated())
        .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(jwtConverter)))
        .addFilterAfter(tenants, BearerTokenAuthenticationFilter.class)
        .addFilterAfter(new in.millos.app.tenancy.TenantStatusFilter(platform), TenantResolutionFilter.class);
    return http.build();
  }

  /** Roles from the mill's own user list when it keeps one (see UserDirectory), otherwise from the sign-in token. */
  @Bean
  JwtAuthenticationConverter jwtConverter(UserDirectory directory) {
    JwtAuthenticationConverter c = new JwtAuthenticationConverter();
    c.setJwtGrantedAuthoritiesConverter(jwt -> {
      String tenantClaim = jwt.getClaimAsString("millos_tenant");
      java.util.UUID tenant;
      try { tenant = tenantClaim == null ? null : java.util.UUID.fromString(tenantClaim); } catch (IllegalArgumentException e) { tenant = null; }
      UserDirectory.Resolution r = directory.resolve(tenant, jwt.getSubject(), jwt.getClaimAsString("email"), jwt.getClaimAsStringList(ROLES_CLAIM));
      Collection<GrantedAuthority> out = r.roles().stream().map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role)).toList();
      return out;
    });
    return c;
  }
}
