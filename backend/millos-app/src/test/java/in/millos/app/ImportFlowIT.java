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

/** Spreadsheet import over HTTP: preview writes nothing, problems stop the import, who may import what. */
@AutoConfigureMockMvc
class ImportFlowIT extends AbstractIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired @Qualifier("platformJdbc") JdbcClient platform;
  UUID mill;

  @BeforeEach
  void seed() {
    mill = platform.sql("insert into tenant(code,name,status) values (?, 'Import Mill','ACTIVE') returning id").param("M" + System.nanoTime() % 100000).query(UUID.class).single();
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String role) {
    return b.with(jwt().jwt(j -> j.subject("u-" + role).claim("millos_tenant", mill.toString()).claim("millos_roles", List.of(role)))
        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void previewThenImport() throws Exception {
    String bad = "{\"fileName\":\"p.csv\",\"rows\":[{\"kind\":\"FARMER\",\"name\":\"Ramaiah\"},{\"kind\":\"FARMER\",\"name\":\"X\",\"mobile\":\"123\"}]}";
    mvc.perform(as(post("/api/v1/import/parties?commit=true"), "SALES").content(bad)).andExpect(status().isForbidden());
    mvc.perform(as(post("/api/v1/import/parties?commit=true"), "OWNER").content(bad))
        .andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(false)).andExpect(jsonPath("$.problems[0].row").value(3));
    mvc.perform(as(post("/api/v1/import/parties?commit=true"), "OWNER").content("{\"fileName\":\"p.csv\",\"rows\":[{\"kind\":\"FARMER\",\"name\":\"Ramaiah\"}]}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(true));
    mvc.perform(as(post("/api/v1/import/parties"), "OWNER").content("{\"rows\":[]}")).andExpect(status().isUnprocessableEntity());
  }
}
