package in.millos.app;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.YearMonth;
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

/** GST returns over HTTP: who may see them and who may record a filing. */
@AutoConfigureMockMvc
class GstFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status,state_code,gstin) values (?, 'GST Mill','ACTIVE','36','36AABCV1234F1Z7') returning id").param("G" + System.nanoTime() % 100000).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String role) {
    return b.with(jwt().jwt(j -> j.subject("u-" + role).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(role)))
        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void viewAndRecordFiling() throws Exception {
    String last = YearMonth.now().minusMonths(1).toString();
    mvc.perform(as(get("/api/v1/gst/returns?period=" + last), "SALES")).andExpect(status().isForbidden());
    mvc.perform(as(get("/api/v1/gst/returns?period=" + last), "CA")).andExpect(status().isOk()).andExpect(jsonPath("$.report.invoices").value(0));
    String body = "{\"period\":\"" + last + "\",\"returnType\":\"GSTR1\",\"arn\":\"AA3610260123456\"}";
    mvc.perform(as(post("/api/v1/gst/filings"), "CA").content(body)).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/gst/filings"), "ACCOUNTANT").content(body)).andExpect(status().isCreated());
    mvc.perform(as(post("/api/v1/gst/filings"), "ACCOUNTANT").content(body)).andExpect(status().isUnprocessableEntity());
  }
}
