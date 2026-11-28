package in.millos.app;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL 16 with the real migrations; the app connects as millos_app so RLS is exercised exactly as in production.
 * By default a Testcontainers database (needs Docker). Without Docker, point the tests at an empty database whose
 * millos_app / millos_platform roles already exist (backend/dev/init-roles.sql):
 *   MILLOS_TEST_DB_URL=jdbc:postgresql://localhost:5432/millos_it MILLOS_TEST_DB_OWNER=postgres MILLOS_TEST_DB_OWNER_PASSWORD=postgres
 *   MILLOS_TEST_ROLE_PASSWORD=millos mvn verify
 */
@SpringBootTest
public abstract class AbstractIntegrationTest {
  private static final String EXTERNAL = System.getenv("MILLOS_TEST_DB_URL");
  static final PostgreSQLContainer<?> PG = EXTERNAL != null ? null
      : new PostgreSQLContainer<>("postgres:16-alpine").withDatabaseName("millos").withInitScript("test-roles.sql");
  static { if (PG != null) PG.start(); }

  private static String env(String k, String dflt) { String v = System.getenv(k); return v == null || v.isBlank() ? dflt : v; }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    String url = PG != null ? PG.getJdbcUrl() : EXTERNAL;
    String owner = PG != null ? PG.getUsername() : env("MILLOS_TEST_DB_OWNER", "postgres");
    String ownerPassword = PG != null ? PG.getPassword() : env("MILLOS_TEST_DB_OWNER_PASSWORD", "postgres");
    String rolePassword = PG != null ? "test" : env("MILLOS_TEST_ROLE_PASSWORD", "millos");
    r.add("spring.flyway.url", () -> url);
    r.add("spring.flyway.user", () -> owner);
    r.add("spring.flyway.password", () -> ownerPassword);
    r.add("spring.datasource.url", () -> url);
    r.add("spring.datasource.username", () -> "millos_app");
    r.add("spring.datasource.password", () -> rolePassword);
    r.add("millos.platform-datasource.url", () -> url);
    r.add("millos.platform-datasource.username", () -> "millos_platform");
    r.add("millos.platform-datasource.password", () -> rolePassword);
    r.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> "");
    r.add("spring.cloud.gcp.core.enabled", () -> "false");
    r.add("spring.cloud.gcp.pubsub.enabled", () -> "false");
    r.add("spring.cloud.gcp.logging.enabled", () -> "false");
    r.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> "http://localhost/unused");
  }
}
