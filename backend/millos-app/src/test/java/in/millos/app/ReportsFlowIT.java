package in.millos.app;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Reports over HTTP: alerts and the daily message for the owner; margins only for those who see the accounts. */
@AutoConfigureMockMvc
class ReportsFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill, plant;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status) values (?, 'Report Mill','ACTIVE') returning id").param("R" + System.nanoTime() % 100000).query(UUID.class).single();
    plant = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(mill).query(UUID.class).single();
    platform.sql("insert into payment(tenant_id, plant_id, payment_no, payee_name, payee_kind, amount, mode, reference, status, requested_by, requested_at) values (?, ?, 'PY-U1-00001', 'K. Ramulu', 'FARMER', 250000, 'RTGS', 'SBIN226123456789', 'PENDING', 'acct', now() - interval '2 days')")
        .params(mill, plant).update();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("u-" + roles[0]).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()));
  }

  @Test
  void ownerSeesAlertsAndTheDailyMessage() throws Exception {
    mvc.perform(as(get("/api/v1/reports/plants/" + plant + "/alerts"), "OWNER"))
        .andExpect(status().isOk()).andExpect(jsonPath("$[0].code").value("PAYMENTS_PENDING")).andExpect(jsonPath("$[0].severity").value("HIGH"));
    mvc.perform(as(get("/api/v1/reports/plants/" + plant + "/daily"), "OWNER"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("Report Mill")));
  }

  @Test
  void marginsAreForThoseWhoSeeTheAccounts() throws Exception {
    String today = java.time.LocalDate.now().toString();
    mvc.perform(as(get("/api/v1/reports/plants/" + plant + "/lot-margins?from=" + today + "&to=" + today), "PURCHASE_MANAGER")).andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/reports/plants/" + plant + "/lot-margins?from=" + today + "&to=" + today), "ACCOUNTANT")).andExpect(status().isOk());
    mvc.perform(as(get("/api/v1/reports/plants/" + plant + "/lot-margins?from=" + today + "&to=2020-01-01"), "OWNER")).andExpect(status().isUnprocessableEntity());
  }
}
