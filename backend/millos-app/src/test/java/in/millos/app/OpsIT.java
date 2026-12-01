package in.millos.app;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.millos.app.ops.NightlyOps;
import in.millos.app.ops.OutboxRelay;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;

/** Operations wiring in the real Spring context: metrics only for platform admins, readiness open, relay and nightly job. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"millos.outbox.relay.enabled=true", "millos.outbox.relay.delay-ms=3600000", "millos.ops.nightly.enabled=true",
    "millos.ops.nightly.cron=-", "millos.events.sink=log"})
// Spring Boot turns metrics export off in tests; the prometheus endpoint exists only with it on.
@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
class OpsIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired OutboxRelay relay;
  @Autowired NightlyOps nightly;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;

  @Test
  void metricsAreForPlatformAdminsAndReadinessIsOpen() throws Exception {
    mvc.perform(get("/actuator/prometheus").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_OWNER")))).andExpect(status().isForbidden());
    mvc.perform(get("/actuator/prometheus").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN")))).andExpect(status().isOk());
    mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
  }

  @Test
  void relayPublishesAndNightlyRuns() {
    java.util.UUID mill = platform.sql("insert into tenant(code,name,status) values (?, 'Ops Mill','ACTIVE') returning id").param("O" + System.nanoTime() % 100000).query(java.util.UUID.class).single();
    platform.sql("insert into outbox_event(tenant_id, aggregate_ref, event_type, payload) values (?, 'x', 'test.event', '{}')").param(mill).update();
    int sent = 0;
    for (int i = 0; i < 100 && platform.sql("select count(*) from outbox_event where published_at is null").query(Long.class).single() > 0; i++) sent += relay.relayOnce();
    assertTrue(sent > 0);
    assertEquals(0L, platform.sql("select count(*) from outbox_event where published_at is null").query(Long.class).single());
    NightlyOps.Report r = nightly.runOnce();
    assertTrue(r.ran());
    assertEquals(List.of(), r.problems());
  }
}
