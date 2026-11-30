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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Credit and debit notes over HTTP: who may ask for them and who may decide. */
@AutoConfigureMockMvc
class NotesFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status,state_code) values (?, 'Notes Mill','ACTIVE','36') returning id").param("N" + System.nanoTime() % 100000).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String role) {
    return b.with(jwt().jwt(j -> j.subject("u-" + role).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(role)))
        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void whoMayAskAndDecide() throws Exception {
    String body = "{\"dispatchId\":\"" + UUID.randomUUID() + "\",\"kind\":\"CREDIT\",\"reasonCode\":\"RATE_REDUCTION\",\"reason\":\"Price agreed lower after dispute\",\"lines\":[]}";
    mvc.perform(as(post("/api/v1/sales/notes"), "ACCOUNTANT").content(body)).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/sales/notes"), "SALES").content(body)).andExpect(status().isNotFound());
    mvc.perform(as(post("/api/v1/sales/notes/" + UUID.randomUUID() + "/decision"), "SALES").content("{\"approve\":true}")).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/sales/notes/" + UUID.randomUUID() + "/decision"), "OWNER").content("{\"approve\":true}")).andExpect(status().isNotFound());
  }
}
