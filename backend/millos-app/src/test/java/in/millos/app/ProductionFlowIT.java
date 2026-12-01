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

/** Production over HTTP: roles, validation, rule wording, mass balance, isolation. Business detail is in the domain tests and service harness. */
@AutoConfigureMockMvc
class ProductionFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status) values (?, 'Mill A','ACTIVE') returning id").param("PA" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Mill B','ACTIVE') returning id").param("PB" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name, capacity_mt_per_day) values (?, 'U1', 'Unit 1', 90) returning id").param(millA).query(UUID.class).single();
    platform.sql("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values (?, ?, 'Silo 1', 'PADDY-1121', 'RECEIPT', 100, 'seed')")
        .params(millA, plantA).update();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("user-" + roles[0]).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  private String openLot() throws Exception {
    String body = mvc.perform(as(post("/api/v1/production/lots"), millA, "PRODUCTION_MANAGER").content("{\"plantId\":\"%s\",\"kind\":\"MILLING\",\"variety\":\"1121\"}".formatted(plantA)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.lotNo").value(org.hamcrest.Matchers.matchesPattern("MILL-U1-\\d{4}"))).andReturn().getResponse().getContentAsString();
    return JsonPath.read(body, "$.id");
  }

  private void out(String id, String fraction, int kg, String loc) throws Exception {
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/outputs"), millA, "PRODUCTION_MANAGER")
        .content("{\"fraction\":\"%s\",\"kg\":%d%s}".formatted(fraction, kg, loc == null ? "" : ",\"location\":\"" + loc + "\""))).andExpect(status().isOk());
  }

  @Test
  void millingLotRunsFromSiloToClosedWithMassBalance() throws Exception {
    String id = openLot();
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/inputs"), millA, "PRODUCTION_MANAGER").content("{\"location\":\"Silo 1\",\"item\":\"PADDY-1121\",\"kg\":100001}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Not enough stock")));
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/inputs"), millA, "PRODUCTION_MANAGER").content("{\"location\":\"Silo 1\",\"item\":\"PADDY-1121\",\"kg\":100000}"))
        .andExpect(jsonPath("$.inputKg").value(100000));
    out(id, "HEAD_RICE", 52000, "Godown A"); out(id, "BROKEN", 13000, "Godown B"); out(id, "REJECTION", 1500, "Godown B");
    out(id, "BRAN", 9500, "Yard"); out(id, "HUSK", 21000, "Yard"); out(id, "MOISTURE_LOSS", 2800, null);
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/outputs"), millA, "PRODUCTION_MANAGER").content("{\"fraction\":\"BRAN\",\"kg\":1000,\"location\":\"Yard\"}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("more than the")));
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/close"), millA, "PRODUCTION_MANAGER").content("{}"))
        .andExpect(jsonPath("$.status").value("CLOSED")).andExpect(jsonPath("$.balance.headRiceYieldPct").value(52.00));
    mvc.perform(as(get("/api/v1/stock/plants/" + plantA + "/balance"), millA, "STORE_MANAGER"))
        .andExpect(jsonPath("$[?(@.item == 'RICE-HEAD-1121')].qty_mt").value(org.hamcrest.Matchers.hasItem(52.000)));
    org.junit.jupiter.api.Assertions.assertNull(platform.sql("select audit_verify(?)").param(millA).query(Long.class).optional().orElse(null));
  }

  @Test
  void rolesAndIsolation() throws Exception {
    String id = openLot();
    mvc.perform(as(post("/api/v1/production/lots"), millA, "GATE_WATCHMAN").content("{\"plantId\":\"%s\",\"kind\":\"MILLING\"}".formatted(plantA))).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/reopen"), millA, "QC_MANAGER").content("{\"reason\":\"x\"}")).andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/production/lots/" + id), millB, "OWNER")).andExpect(status().isNotFound());
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/outputs"), millB, "OWNER").content("{\"fraction\":\"BRAN\",\"kg\":1,\"location\":\"Yard\"}")).andExpect(status().isNotFound());
    mvc.perform(as(post("/api/v1/production/lots/" + id + "/outputs"), millA, "PRODUCTION_MANAGER").content("{\"fraction\":\"GOLD\",\"kg\":1}"))
        .andExpect(status().isUnprocessableEntity());
  }
}
