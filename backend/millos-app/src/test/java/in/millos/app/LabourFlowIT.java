package in.millos.app;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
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

/** Labour over HTTP: who may hire, mark attendance, prepare and approve wages. */
@AutoConfigureMockMvc
class LabourFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill, plant;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status) values (?, 'Labour Mill','ACTIVE') returning id").param("L" + System.nanoTime() % 100000).query(UUID.class).single();
    plant = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(mill).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String role) {
    return b.with(jwt().jwt(j -> j.subject("u-" + role).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(role)))
        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void hireMarkPrepareApprove() throws Exception {
    String worker = "{\"plantId\":\"" + plant + "\",\"code\":\"W-1\",\"name\":\"Ramulu\",\"kind\":\"CASUAL\",\"dailyRate\":500}";
    mvc.perform(as(post("/api/v1/labour/workers"), "STORE_MANAGER").content(worker)).andExpect(status().isForbidden());
    String id = JsonPath.read(mvc.perform(as(post("/api/v1/labour/workers"), "OWNER").content(worker)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    String day = LocalDate.now().minusDays(1).toString();
    mvc.perform(as(post("/api/v1/labour/attendance"), "STORE_MANAGER").content("{\"plantId\":\"" + plant + "\",\"date\":\"" + day + "\",\"marks\":[{\"workerId\":\"" + id + "\",\"status\":\"P\"}]}"))
        .andExpect(status().isOk());
    String sheet = JsonPath.read(mvc.perform(as(post("/api/v1/labour/wage-sheets"), "ACCOUNTANT").content("{\"plantId\":\"" + plant + "\",\"from\":\"" + day + "\",\"to\":\"" + day + "\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value(500.0)).andReturn().getResponse().getContentAsString(), "$.id");
    mvc.perform(as(post("/api/v1/labour/wage-sheets/" + sheet + "/approve"), "ACCOUNTANT").content("{}")).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/labour/wage-sheets/" + sheet + "/approve"), "OWNER").content("{}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
  }
}
