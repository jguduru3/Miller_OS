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

/** CMR over HTTP: agreements by the owner, CMR trucks tied to an agreement at the gate, roles and isolation. */
@AutoConfigureMockMvc
class CmrFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status,state_code) values (?, 'CMR Mill','ACTIVE','36') returning id").param("C" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Other Mill','ACTIVE') returning id").param("D" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(millA).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("u-" + roles[0]).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  private String token(String type, String agreement) {
    return """
        {"plantId":"%s","vehicleNo":"TS 05 UB %d","tempVehicle":false,"driverName":"Raju","driverPhone":"9876543210","partyName":"Civil Supplies","purchaseType":"%s","variety":"1121","bags":400%s}"""
        .formatted(plantA, 1000 + (int) (System.nanoTime() % 8000), type, agreement == null ? "" : ",\"cmrAgreementId\":\"" + agreement + "\"");
  }

  @Test
  void agreementsAndTrucks() throws Exception {
    mvc.perform(as(post("/api/v1/cmr/agreements"), millA, "SALES").content("{}")).andExpect(status().isForbidden());
    String body = mvc.perform(as(post("/api/v1/cmr/agreements"), millA, "OWNER").content("""
        {"season":"Kharif 2026-27","agency":"TSCSC","riceType":"RAW","paddyAllottedMt":5000,"outturnPct":67,"frkRiceKgPerKernelKg":100,"deadline":"2027-03-31"}"""))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    String id = JsonPath.read(body, "$.id");
    mvc.perform(as(post("/api/v1/gate/tokens"), millA, "GATE_WATCHMAN").content(token("CMR", null)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("CMR agreement")));
    mvc.perform(as(post("/api/v1/gate/tokens"), millA, "GATE_WATCHMAN").content(token("CMR", id))).andExpect(status().isCreated());
    mvc.perform(as(get("/api/v1/cmr/agreements"), millA, "GATE_WATCHMAN")).andExpect(jsonPath("$[0].riceType").value("RAW")).andExpect(jsonPath("$[0].status").value("OPEN"));
    mvc.perform(as(get("/api/v1/cmr/agreements"), millB, "OWNER")).andExpect(jsonPath("$.length()").value(0));
  }
}
