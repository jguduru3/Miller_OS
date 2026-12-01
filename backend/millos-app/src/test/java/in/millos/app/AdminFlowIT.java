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
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Users through the real sign-in converter: once a mill keeps users, roles come from its list, not from the token. */
@AutoConfigureMockMvc
class AdminFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired JwtAuthenticationConverter converter;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status) values (?, 'Mill U','ACTIVE') returning id").param("U" + System.nanoTime() % 100000).query(UUID.class).single();
  }

  /** Signed in as subject, with these roles in the token and this email; authorities computed by the application's converter. */
  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String subject, String email, String... tokenRoles) {
    return b.with(jwt().jwt(j -> { j.subject(subject).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(tokenRoles)); if (email != null) j.claim("email", email); })
        .authorities(t -> converter.convert(t).getAuthorities())).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void theMillsListDecidesRoles() throws Exception {
    mvc.perform(as(post("/api/v1/admin/users"), "sub-owner", null, "OWNER").content("{\"email\":\"lakshmi@mill.in\",\"displayName\":\"Lakshmi\",\"roles\":[\"ACCOUNTANT\"]}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("INVITED"));
    mvc.perform(as(get("/api/v1/admin/users"), "sub-stranger", "stranger@gmail.com", "OWNER")).andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/accounts/plants/" + UUID.randomUUID() + "/payables"), "sub-lakshmi", "lakshmi@mill.in", "OWNER")).andExpect(status().isOk());
    mvc.perform(as(get("/api/v1/admin/users"), "sub-lakshmi", "lakshmi@mill.in", "OWNER")).andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/admin/users"), "sub-owner", null)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
  }

  @Test
  void settingsAreBoundedAndReasoned() throws Exception {
    mvc.perform(as(post("/api/v1/admin/settings/accounts/paymentApprovalInr"), "sub-owner", null, "OWNER").content("{\"value\":\"250000\"}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("reason")));
    mvc.perform(as(post("/api/v1/admin/settings/accounts/paymentApprovalInr"), "sub-owner", null, "OWNER").content("{\"value\":\"250000\",\"reason\":\"Paddy season payments\"}"))
        .andExpect(status().isOk());
    mvc.perform(as(get("/api/v1/admin/settings"), "sub-owner", null, "OWNER")).andExpect(jsonPath("$[?(@.key == 'paymentApprovalInr')].value").value(org.hamcrest.Matchers.hasItem(250000)));
  }
}
