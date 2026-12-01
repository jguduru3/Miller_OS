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

/** Energy over HTTP: owners add meters, maintenance staff read them, the summary prices the units. */
@AutoConfigureMockMvc
class EnergyFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill, plant;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status) values (?, 'Energy Mill','ACTIVE') returning id").param("E" + System.nanoTime() % 100000).query(UUID.class).single();
    plant = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(mill).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String role) {
    return b.with(jwt().jwt(j -> j.subject("u-" + role).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(role)))
        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void meterReadingSummary() throws Exception {
    String meter = "{\"plantId\":\"" + plant + "\",\"code\":\"HT-1\",\"kind\":\"GRID\",\"multiplier\":200,\"openingKwh\":12500}";
    mvc.perform(as(post("/api/v1/energy/meters"), "MAINTENANCE").content(meter)).andExpect(status().isForbidden());
    String id = JsonPath.read(mvc.perform(as(post("/api/v1/energy/meters"), "OWNER").content(meter)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    String day = LocalDate.now().minusDays(1).toString();
    mvc.perform(as(post("/api/v1/energy/meters/" + id + "/readings"), "MAINTENANCE").content("{\"readingDate\":\"" + day + "\",\"registerKwh\":12540}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.kwh").value(8000.0));
    mvc.perform(as(post("/api/v1/energy/meters/" + id + "/readings"), "MAINTENANCE").content("{\"readingDate\":\"" + day + "\",\"registerKwh\":12541}"))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(as(get("/api/v1/energy/plants/" + plant + "/summary?from=" + day + "&to=" + day), "OWNER"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.totals.gridKwh").value(8000.0)).andExpect(jsonPath("$.totals.cost.gridCost").value(60000.0));
  }
}
