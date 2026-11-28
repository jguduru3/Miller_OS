package in.millos.app.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Calls a Vertex AI online prediction endpoint (one endpoint per model, e.g. yield forecast, CMR risk, tare anomaly).
 * Enabled with millos.ai.provider=vertex once a model trained on the BigQuery event history is deployed.
 */
@Component
@ConditionalOnProperty(name = "millos.ai.provider", havingValue = "vertex")
public class VertexAiPredictionAdapter implements PredictionPort {
  private final RestClient http = RestClient.create();
  private final ObjectMapper json;
  private final String project;
  private final String region;
  private final Map<String, String> endpoints;

  public VertexAiPredictionAdapter(ObjectMapper json, @Value("${millos.ai.vertex.project}") String project, @Value("${millos.ai.vertex.region}") String region,
                                   VertexEndpoints endpoints) {
    this.json = json; this.project = project; this.region = region; this.endpoints = endpoints.endpoints();
  }

  @Override
  public Prediction predict(String model, Map<String, Object> features) {
    String endpoint = endpoints.get(model);
    if (endpoint == null) throw new IllegalArgumentException("No Vertex endpoint configured for " + model);
    try {
      GoogleCredentials creds = GoogleCredentials.getApplicationDefault().createScoped("https://www.googleapis.com/auth/cloud-platform");
      creds.refreshIfExpired();
      JsonNode res = http.post()
          .uri("https://{r}-aiplatform.googleapis.com/v1/projects/{p}/locations/{r}/endpoints/{e}:predict", Map.of("r", region, "p", project, "e", endpoint))
          .header("Authorization", "Bearer " + creds.getAccessToken().getTokenValue())
          .contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("instances", List.of(features)))
          .retrieve().body(JsonNode.class);
      JsonNode first = res.path("predictions").path(0);
      @SuppressWarnings("unchecked")
      Map<String, Object> out = json.convertValue(first, Map.class);
      return new Prediction(model, res.path("deployedModelId").asText("vertex"), out, first.path("confidence").asDouble(0), Map.of("source", "vertex"));
    } catch (java.io.IOException e) {
      throw new IllegalStateException("Vertex AI prediction failed for " + model, e);
    }
  }

  @org.springframework.boot.context.properties.ConfigurationProperties("millos.ai.vertex")
  public record VertexEndpoints(Map<String, String> endpoints) {}
}
