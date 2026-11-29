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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class GateFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID millA, millB, plantA;

  @BeforeEach
  void seed() {
    millA = platform.sql("insert into tenant(code,name,status) values (?, 'Mill A','ACTIVE') returning id").param("A" + System.nanoTime() % 100000).query(UUID.class).single();
    millB = platform.sql("insert into tenant(code,name,status) values (?, 'Mill B','ACTIVE') returning id").param("B" + System.nanoTime() % 100000).query(UUID.class).single();
    plantA = platform.sql("insert into plant(tenant_id, code, name, capacity_mt_per_day) values (?, 'U1', 'Unit 1', 90) returning id").param(millA).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String... roles) {
    return b.with(jwt().jwt(j -> j.subject("user-" + roles[0]).claim("millos_tenant", tenant.toString()).claim("millos_roles", List.of(roles)))
        .authorities(java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList()))
        .contentType(MediaType.APPLICATION_JSON);
  }

  /** Registers WB-1 for mill A through the API (as the owner) and returns its key, exactly as the edge gateway would be configured. */
  private byte[] registerWeighbridge() throws Exception {
    String body = mvc.perform(as(post("/api/v1/devices/weighbridges"), millA, "OWNER").content("{\"plantId\":\"%s\",\"code\":\"WB-1\"}".formatted(plantA)))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    return java.util.HexFormat.of().parseHex(JsonPath.<String>read(body, "$.deviceKey"));
  }

  /** What the edge gateway returns under "reading" for GET /weight?token=id, signed with the device key. */
  private static String signed(byte[] key, String tokenId, long kg) {
    long now = java.time.Instant.now().getEpochSecond();
    String nonce = UUID.randomUUID().toString();
    String sig = new in.millos.domain.gate.WeighbridgeReading("WB-1", tokenId, kg, now, nonce).sign(key);
    return "{\"manual\":false,\"reading\":{\"device\":\"WB-1\",\"token\":\"%s\",\"kg\":%d,\"signedAt\":%d,\"nonce\":\"%s\",\"signature\":\"%s\"}}"
        .formatted(tokenId, kg, now, nonce, sig);
  }

  private String open() throws Exception {
    String body = mvc.perform(as(post("/api/v1/gate/tokens"), millA, "GATE_WATCHMAN").content("""
        {"plantId":"%s","vehicleNo":"ts 05 ub 1234","tempVehicle":false,"driverName":"Ramulu","driverPhone":"9876543210",
         "partyName":"Gurpreet Singh","purchaseType":"DIRECT","variety":"BPT5204","bags":560}""".formatted(plantA)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.stage").value("GATE_ENTRY")).andReturn().getResponse().getContentAsString();
    return JsonPath.read(body, "$.id");
  }

  @Test
  void fullIntakeProducesBillStockAndIntactAuditChain() throws Exception {
    byte[] key = registerWeighbridge();
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "GATE_WATCHMAN")).andExpect(status().isOk());
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "QC_MANAGER").content("{\"moisturePct\":17.4,\"foreignMatterPct\":0.7}")).andExpect(status().isOk());
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR").header("Idempotency-Key", "wb1:1")
        .content(signed(key, id, 30200))).andExpect(jsonPath("$.stage").value("UNLOADING"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/unload"), millA, "STORE_MANAGER").content("{\"godown\":\"Silo 1\",\"bags\":610}")).andExpect(status().isOk());
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR").header("Idempotency-Key", "wb1:2")
        .content(signed(key, id, 10050))).andExpect(jsonPath("$.netMt").value(20.15));
    // Moisture typed at billing is ignored: the bill uses the lab's 17.4% / 0.7% stored on the token.
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/bill"), millA, "PURCHASE_MANAGER").content("{\"ratePerQuintal\":4420,\"advanceOutstanding\":0,\"moisturePct\":12,\"foreignMatterPct\":0}"))
        .andExpect(jsonPath("$.payableQuintals").value(196.74)).andExpect(jsonPath("$.paddyValue").value(869590.80));
    org.junit.jupiter.api.Assertions.assertEquals(1L, platform.sql("select count(*) from purchase_bill where token_id = ?::uuid and bill_no like 'PB-U1-%' and moisture_pct = 17.4").param(id).query(Long.class).single());
    mvc.perform(as(get("/api/v1/stock/plants/" + plantA + "/balance"), millA, "STORE_MANAGER")).andExpect(jsonPath("$[0].qty_mt").value(20.15));
    org.junit.jupiter.api.Assertions.assertNull(platform.sql("select audit_verify(?)").param(millA).query(Long.class).optional().orElse(null));
  }

  @Test
  void replayedWeighmentIsAppliedOnce() throws Exception {
    byte[] key = registerWeighbridge();
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "OWNER"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "OWNER").content("{\"moisturePct\":17,\"foreignMatterPct\":1}"));
    String reading = signed(key, id, 28420);
    for (int i = 0; i < 3; i++)
      mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "OWNER").header("Idempotency-Key", "edge:77")
          .content(reading)).andExpect(status().isOk());
    org.junit.jupiter.api.Assertions.assertEquals(1L, platform.sql("select count(*) from weighment where token_id = ?::uuid").param(id).query(Long.class).single());
  }

  @Test
  void aWeightTypedByTheBrowserIsRefused() throws Exception {
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "OWNER"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "OWNER").content("{\"moisturePct\":17,\"foreignMatterPct\":1}"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR").content("{\"mt\":28.42,\"stable\":true,\"manual\":false,\"deviceId\":\"WB-1\"}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Capture the weight from the weighbridge indicator")));
  }

  @Test
  void aTamperedOrMovedReadingIsRefused() throws Exception {
    byte[] key = registerWeighbridge();
    String id = open(), other;
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "OWNER"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "OWNER").content("{\"moisturePct\":17,\"foreignMatterPct\":1}"));
    String tampered = signed(key, id, 28420).replace("\"kg\":28420", "\"kg\":38420");
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR").content(tampered))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("The weighbridge reading was altered")));
    other = UUID.randomUUID().toString();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR").content(signed(key, other, 28420)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value("This weighbridge reading was taken for another token"));
    org.junit.jupiter.api.Assertions.assertEquals(0L, platform.sql("select count(*) from weighment where token_id = ?::uuid").param(id).query(Long.class).single());
  }

  @Test
  void aManualWeightNeedsAnotherPersonsApprovalBeforeBilling() throws Exception {
    byte[] key = registerWeighbridge();
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "GATE_WATCHMAN"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "QC_MANAGER").content("{\"moisturePct\":17.4,\"foreignMatterPct\":0.7}"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR")
        .content("{\"mt\":30.20,\"manual\":true,\"reason\":\"Indicator display fault\",\"deviceId\":\"WB-1\"}"))
        .andExpect(jsonPath("$.manualPendingApproval").value(true));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/unload"), millA, "STORE_MANAGER").content("{\"godown\":\"Silo 1\",\"bags\":610}"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "WEIGHBRIDGE_OPERATOR").content(signed(key, id, 10050)));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/bill"), millA, "PURCHASE_MANAGER").content("{\"ratePerQuintal\":4420,\"advanceOutstanding\":0}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("waiting for approval")));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/approve-manual-weight"), millA, "WEIGHBRIDGE_OPERATOR").content("{}")).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/approve-manual-weight"), millA, "OWNER").content("{\"note\":\"matches printout\"}")).andExpect(status().isOk());
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/bill"), millA, "PURCHASE_MANAGER").content("{\"ratePerQuintal\":4420,\"advanceOutstanding\":0}"))
        .andExpect(jsonPath("$.payableQuintals").value(196.74));
  }

  @Test
  void anApproverCanCancelAWeighedLoadBeforeStock() throws Exception {
    byte[] key = registerWeighbridge();
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "OWNER"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "OWNER").content("{\"moisturePct\":17,\"foreignMatterPct\":1}"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "OWNER").content(signed(key, id, 28420)));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/cancel"), millA, "GATE_WATCHMAN").content("{\"reason\":\"left\"}")).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/cancel"), millA, "OWNER").content("{\"reason\":\"Vehicle left without unloading\"}"))
        .andExpect(jsonPath("$.stage").value("CANCELLED"));
  }

  @Test
  void anotherMillCannotSeeOrTouchTheToken() throws Exception {
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millB, "OWNER")).andExpect(status().isNotFound());
    mvc.perform(as(get("/api/v1/gate/plants/" + plantA + "/board"), millB, "OWNER")).andExpect(jsonPath("$.length()").value(0));
  }

  @Test
  void caCannotOpenTokens() throws Exception {
    // A well-formed request, so the refusal is the permission check (body validation runs before method security).
    mvc.perform(as(post("/api/v1/gate/tokens"), millA, "CA").content("""
        {"plantId":"%s","vehicleNo":"TS 09 CA 0001","tempVehicle":false,"driverName":"D","driverPhone":"9876543210",
         "partyName":"P","purchaseType":"DIRECT","variety":"BPT5204","bags":10}""".formatted(plantA)))
        .andExpect(status().isForbidden());
    org.junit.jupiter.api.Assertions.assertEquals(0L, platform.sql("select count(*) from gate_token where tenant_id = ? and vehicle_no = 'TS 09 CA 0001'").param(millA).query(Long.class).single());
  }

  @Test
  void aVehicleCannotHoldTwoOpenTokensAndAWeighedLoadCannotBeRejected() throws Exception {
    byte[] key = registerWeighbridge();
    String id = open();
    mvc.perform(as(post("/api/v1/gate/tokens"), millA, "GATE_WATCHMAN").content("""
        {"plantId":"%s","vehicleNo":"TS05UB1234","tempVehicle":false,"driverName":"R","driverPhone":"9876543210",
         "partyName":"P","purchaseType":"DIRECT","variety":"BPT5204","bags":10}""".formatted(plantA)))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.matchesPattern("Vehicle TS05UB1234 already has an open token #\\d+")));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/send-to-quality"), millA, "OWNER"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/quality"), millA, "OWNER").content("{\"moisturePct\":17,\"foreignMatterPct\":1}"));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/weighments"), millA, "OWNER").content(signed(key, id, 28420)));
    mvc.perform(as(post("/api/v1/gate/tokens/" + id + "/reject"), millA, "OWNER").content("{\"reason\":\"changed mind\"}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value("Only a load at the gate or quality desk can be rejected"));
  }
}
