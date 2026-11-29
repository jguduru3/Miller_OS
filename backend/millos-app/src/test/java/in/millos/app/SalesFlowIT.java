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

/** Sales over HTTP: order, credit, dispatch as an invoice, vehicle and e-way rules, roles and isolation. */
@AutoConfigureMockMvc
class SalesFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status,state_code,gstin) values (?, 'Mill A','ACTIVE','03','03AAACV1234E1Z5') returning id").param("SA" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Mill B','ACTIVE') returning id").param("SB" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(millA).query(UUID.class).single();
    platform.sql("insert into stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) values (?, ?, 'Yard', 'BRAN', 'RECEIPT', 50, 'seed')").params(millA, plantA).update();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("user-" + roles[0]).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void orderToInvoice() throws Exception {
    String c = mvc.perform(as(post("/api/v1/sales/customers"), millA, "SALES").content("{\"name\":\"Sunrise Solvent\",\"stateCode\":\"03\",\"creditLimitInr\":500000}"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    String customer = JsonPath.read(c, "$.id");
    String o = mvc.perform(as(post("/api/v1/sales/orders"), millA, "SALES").content("""
        {"plantId":"%s","customerId":"%s","lines":[{"item":"BRAN","qtyMt":20,"ratePerQtl":1800,"gstPct":5}]}""".formatted(plantA, customer)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CONFIRMED")).andReturn().getResponse().getContentAsString();
    String orderId = JsonPath.read(o, "$.id");
    String line = mvc.perform(as(get("/api/v1/sales/orders/" + orderId), millA, "SALES")).andReturn().getResponse().getContentAsString();
    Number lineId = JsonPath.read(line, "$.lines[0].id");
    mvc.perform(as(post("/api/v1/sales/dispatches"), millA, "STORE_MANAGER").content("""
        {"orderId":"%s","vehicleNo":"tgfhg","lines":[{"orderLineId":%d,"qtyMt":5,"location":"Yard"}]}""".formatted(orderId, lineId.longValue())))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("not a vehicle registration")));
    mvc.perform(as(post("/api/v1/sales/dispatches"), millA, "STORE_MANAGER").content("""
        {"orderId":"%s","vehicleNo":"PB 10 AB 4521","distanceKm":120,"ewayBillNo":"331009876543","lines":[{"orderLineId":%d,"qtyMt":20,"location":"Yard"}]}""".formatted(orderId, lineId.longValue())))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.invoiceNo").value(org.hamcrest.Matchers.matchesPattern("U1/\\d{2}-\\d{2}/00001")))
        .andExpect(jsonPath("$.total").value(378000.00)).andExpect(jsonPath("$.orderStatus").value("CLOSED"));
    org.junit.jupiter.api.Assertions.assertNull(platform.sql("select audit_verify(?)").param(millA).query(Long.class).optional().orElse(null));
  }

  @Test
  void rolesAndIsolation() throws Exception {
    mvc.perform(as(post("/api/v1/sales/customers"), millA, "GATE_WATCHMAN").content("{\"name\":\"X\",\"stateCode\":\"03\"}")).andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/sales/customers"), millB, "OWNER")).andExpect(jsonPath("$.length()").value(0));
  }
}
