package in.millos.app;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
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

/** QC over HTTP: roles, computed verdicts, QC hold, concession, certificate, isolation. */
@AutoConfigureMockMvc
class QcFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA, lot;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status) values (?, 'Mill A','ACTIVE') returning id").param("QA" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Mill B','ACTIVE') returning id").param("QB" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(millA).query(UUID.class).single();
    lot = platform.sql("insert into production_lot(tenant_id, plant_id, lot_no, kind, variety, status) values (?, ?, 'SRTX-U1-0001', 'SORTEX', '1121', 'OPEN') returning id")
        .params(millA, plantA).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("user-" + roles[0]).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void failedLotIsHeldUntilConcessionAndCertificateFollows() throws Exception {
    mvc.perform(as(post("/api/v1/qc/specs"), millA, "QC_MANAGER").content("""
        {"code":"BASMATI-EXPORT","variety":"1121","limits":[{"parameter":"brokenPct","max":5,"severity":"FAIL"},{"parameter":"brokenPct","max":4,"severity":"WATCH"}]}"""))
        .andExpect(status().isCreated());
    String body = mvc.perform(as(post("/api/v1/qc/tests"), millA, "QC_MANAGER").content("{\"lotId\":\"%s\",\"results\":{\"brokenPct\":5.6}}".formatted(lot)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.verdict").value("FAIL")).andExpect(jsonPath("$.lotState").value("HELD")).andReturn().getResponse().getContentAsString();
    String testId = JsonPath.read(body, "$.id");
    mvc.perform(as(get("/api/v1/qc/tests/" + testId + "/certificate"), millA, "QC_MANAGER")).andExpect(status().isUnprocessableEntity());
    // The QC manager may approve QC work, but not a concession on a test they ran: refused as a business rule.
    mvc.perform(as(post("/api/v1/qc/lots/" + lot + "/release"), millA, "QC_MANAGER").content("{\"reason\":\"Buyer accepted by email\"}")).andExpect(status().isUnprocessableEntity());
    mvc.perform(as(post("/api/v1/qc/lots/" + lot + "/release"), millA, "OWNER").content("{\"reason\":\"Buyer accepted 5.6% broken by email\"}"))
        .andExpect(jsonPath("$.state").value("RELEASED_UNDER_CONCESSION"));
    mvc.perform(as(get("/api/v1/qc/tests/" + testId + "/certificate"), millA, "OWNER")).andExpect(jsonPath("$.concession").value("Buyer accepted 5.6% broken by email"));
    org.junit.jupiter.api.Assertions.assertNull(platform.sql("select audit_verify(?)").param(millA).query(Long.class).optional().orElse(null));
  }

  @Test
  void rolesValidationAndIsolation() throws Exception {
    mvc.perform(as(post("/api/v1/qc/specs"), millA, "PRODUCTION_MANAGER").content("{\"code\":\"X\",\"limits\":[{\"parameter\":\"a\",\"max\":1,\"severity\":\"FAIL\"}]}"))
        .andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/qc/tests"), millA, "QC_MANAGER").content("{\"lotId\":\"%s\",\"results\":{\"brokenPct\":3}}".formatted(lot)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("No active specification")));
    mvc.perform(as(get("/api/v1/qc/lots/" + lot + "/status"), millB, "OWNER")).andExpect(status().isNotFound());
    mvc.perform(as(get("/api/v1/qc/specs"), millB, "OWNER")).andExpect(jsonPath("$.length()").value(0));
  }
}
