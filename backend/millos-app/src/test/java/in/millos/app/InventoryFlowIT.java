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

/** Inventory over HTTP: capacity, transfers, counts with approval, roles and isolation. */
@AutoConfigureMockMvc
class InventoryFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status) values (?, 'Mill A','ACTIVE') returning id").param("IA" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Mill B','ACTIVE') returning id").param("IB" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(millA).query(UUID.class).single();
    platform.sql("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values (?, ?, 'Silo 1', 'PADDY-1121', 'RECEIPT', 50, 'seed')").params(millA, plantA).update();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("user-" + roles[0]).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void transferCapacityAndCountApproval() throws Exception {
    mvc.perform(as(post("/api/v1/stock/locations"), millA, "STORE_MANAGER").content("{\"plantId\":\"%s\",\"code\":\"Godown A\",\"kind\":\"GODOWN\",\"capacityMt\":20}".formatted(plantA)))
        .andExpect(status().isOk());
    mvc.perform(as(post("/api/v1/stock/transfers"), millA, "STORE_MANAGER").content("{\"plantId\":\"%s\",\"from\":\"Silo 1\",\"to\":\"Godown A\",\"item\":\"PADDY-1121\",\"qtyMt\":21}".formatted(plantA)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Location over capacity")));
    mvc.perform(as(post("/api/v1/stock/transfers"), millA, "STORE_MANAGER").content("{\"plantId\":\"%s\",\"from\":\"Silo 1\",\"to\":\"Godown A\",\"item\":\"PADDY-1121\",\"qtyMt\":20}".formatted(plantA)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.transferRef").value("TR-U1-00001"));
    String body = mvc.perform(as(post("/api/v1/stock/counts"), millA, "STORE_MANAGER").content("{\"plantId\":\"%s\",\"location\":\"Silo 1\",\"item\":\"PADDY-1121\",\"physicalMt\":28,\"ratePerQuintal\":2300}".formatted(plantA)))
        .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.needsOwnerApproval").value(true)).andReturn().getResponse().getContentAsString();
    String id = JsonPath.read(body, "$.id");
    mvc.perform(as(post("/api/v1/stock/counts/" + id + "/decision"), millA, "STORE_MANAGER").content("{\"approve\":true}"))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(as(post("/api/v1/stock/counts/" + id + "/decision"), millA, "OWNER").content("{\"approve\":true,\"reason\":\"Recounted\"}"))
        .andExpect(jsonPath("$.status").value("POSTED"));
    mvc.perform(as(get("/api/v1/stock/plants/" + plantA + "/balance"), millA, "STORE_MANAGER"))
        .andExpect(jsonPath("$[?(@.location == 'Silo 1')].qty_mt").value(org.hamcrest.Matchers.hasItem(28.000)));
    org.junit.jupiter.api.Assertions.assertNull(platform.sql("select audit_verify(?)").param(millA).query(Long.class).optional().orElse(null));
  }

  @Test
  void rolesAndIsolation() throws Exception {
    mvc.perform(as(post("/api/v1/stock/transfers"), millA, "SALES").content("{\"plantId\":\"%s\",\"from\":\"Silo 1\",\"to\":\"Godown A\",\"item\":\"PADDY-1121\",\"qtyMt\":1}".formatted(plantA)))
        .andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/stock/plants/" + plantA + "/locations"), millB, "OWNER")).andExpect(jsonPath("$.length()").value(0));
    mvc.perform(as(get("/api/v1/stock/plants/" + plantA + "/ageing"), millB, "OWNER")).andExpect(jsonPath("$.length()").value(0));
  }
}
