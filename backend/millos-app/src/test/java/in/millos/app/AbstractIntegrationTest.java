package in.millos.app;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Real PostgreSQL 16 with the real migrations; the app connects as millos_app so RLS is exercised exactly as in production. */
@SpringBootTest
@Testcontainers
public abstract class AbstractIntegrationTest {
  static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine").withDatabaseName("millos").withInitScript("test-roles.sql");
  static { PG.start(); }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("spring.flyway.url", PG::getJdbcUrl);
    r.add("spring.flyway.user", PG::getUsername);
    r.add("spring.flyway.password", PG::getPassword);
    r.add("spring.datasource.url", PG::getJdbcUrl);
    r.add("spring.datasource.username", () -> "millos_app");
    r.add("spring.datasource.password", () -> "test");
    r.add("millos.platform-datasource.url", PG::getJdbcUrl);
    r.add("millos.platform-datasource.username", () -> "millos_platform");
    r.add("millos.platform-datasource.password", () -> "test");
    r.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> "");
    r.add("spring.cloud.gcp.core.enabled", () -> "false");
    r.add("spring.cloud.gcp.pubsub.enabled", () -> "false");
    r.add("spring.cloud.gcp.logging.enabled", () -> "false");
    r.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> "http://localhost/unused");
  }
}
