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

/** Accounts over HTTP: cash limits, payment approval, Tally download, roles and isolation. */
@AutoConfigureMockMvc
class AccountsFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA, customer, bill;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status,state_code) values (?, 'Mill A','ACTIVE','03') returning id").param("AA" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Mill B','ACTIVE') returning id").param("AB" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name) values (?, 'U1', 'Unit 1') returning id").param(millA).query(UUID.class).single();
    customer = platform.sql("insert into party(tenant_id, kind, name, state_code) values (?, 'CUSTOMER', 'Balaji Boilers', '03') returning id").param(millA).query(UUID.class).single();
    UUID token = platform.sql("insert into gate_token(tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage) values (?, ?, 77, 'PB 10 AB 7777', 'Raju Grain Traders', 'DIRECT', 'BILLING') returning id")
        .params(millA, plantA).query(UUID.class).single();
    bill = platform.sql("insert into purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, net_payable, plant_id) values (?, ?, 'PB-U1-77', 100, 2400, 240000, 240000, ?) returning id")
        .params(millA, token, plantA).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String user, String... roles) {
    return b.with(jwt().jwt(j -> j.subject(user).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void cashLimitsApprovalAndTally() throws Exception {
    mvc.perform(as(post("/api/v1/accounts/receipts"), millA, "acct", "ACCOUNTANT").content("{\"plantId\":\"%s\",\"customerId\":\"%s\",\"amount\":200000,\"mode\":\"CASH\"}".formatted(plantA, customer)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("269ST")));
    mvc.perform(as(post("/api/v1/accounts/payments"), millA, "acct", "ACCOUNTANT").content("{\"plantId\":\"%s\",\"billIds\":[\"%s\"],\"amount\":15000,\"mode\":\"CASH\"}".formatted(plantA, bill)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("40A(3)")));
    String id = com.jayway.jsonpath.JsonPath.read(mvc.perform(as(post("/api/v1/accounts/payments"), millA, "acct", "ACCOUNTANT")
        .content("{\"plantId\":\"%s\",\"billIds\":[\"%s\"],\"amount\":240000,\"mode\":\"RTGS\",\"reference\":\"SBIN226123456789\"}".formatted(plantA, bill)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING")).andReturn().getResponse().getContentAsString(), "$.id");
    mvc.perform(as(post("/api/v1/accounts/payments/" + id + "/decision"), millA, "acct", "ACCOUNTANT").content("{\"approve\":true}")).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/accounts/payments/" + id + "/decision"), millA, "owner", "OWNER").content("{\"approve\":true}")).andExpect(jsonPath("$.status").value("PAID"));
    String today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString();
    mvc.perform(as(get("/api/v1/accounts/plants/" + plantA + "/tally?from=" + today + "&to=" + today), millA, "acct", "ACCOUNTANT"))
        .andExpect(status().isOk()).andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("millos-tally-")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("VCHTYPE=\"Payment\"")));
  }

  @Test
  void rolesAndIsolation() throws Exception {
    mvc.perform(as(post("/api/v1/accounts/receipts"), millA, "sales", "SALES").content("{\"plantId\":\"%s\",\"customerId\":\"%s\",\"amount\":100,\"mode\":\"CASH\"}".formatted(plantA, customer)))
        .andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/accounts/plants/" + plantA + "/payables"), millB, "owner", "OWNER")).andExpect(jsonPath("$.bills.length()").value(0));
  }
}
