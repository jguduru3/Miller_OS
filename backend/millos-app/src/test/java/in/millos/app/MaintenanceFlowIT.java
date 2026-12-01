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

/** Maintenance over HTTP: who may register machines, report and close breakdowns. */
@AutoConfigureMockMvc
class MaintenanceFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill, plant;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status) values (?, 'Maint Mill','ACTIVE') returning id").param("M" + System.nanoTime() % 100000).query(UUID.class).single();
    plant = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(mill).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String role) {
    return b.with(jwt().jwt(j -> j.subject("u-" + role).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(role)))
        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void registerReportClose() throws Exception {
    String machine = "{\"plantId\":\"" + plant + "\",\"code\":\"HUSK-1\",\"name\":\"Husker 1\",\"kind\":\"HUSKER\"}";
    mvc.perform(as(post("/api/v1/maintenance/machines"), "PRODUCTION_MANAGER").content(machine)).andExpect(status().isForbidden());
    String id = JsonPath.read(mvc.perform(as(post("/api/v1/maintenance/machines"), "OWNER").content(machine)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString(), "$.id");
    String bd = JsonPath.read(mvc.perform(as(post("/api/v1/maintenance/breakdowns"), "PRODUCTION_MANAGER")
        .content("{\"machineId\":\"" + id + "\",\"severity\":\"STOPPED\",\"description\":\"Rolls slipping\"}")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString(), "$.id");
    mvc.perform(as(post("/api/v1/maintenance/breakdowns"), "PRODUCTION_MANAGER").content("{\"machineId\":\"" + id + "\",\"severity\":\"STOPPED\",\"description\":\"Again it stopped\"}"))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(as(post("/api/v1/maintenance/breakdowns/" + bd + "/close"), "MAINTENANCE").content("{\"action\":\"Replaced both rubber rolls\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.downtimeMinutes").isNumber());
  }
}
