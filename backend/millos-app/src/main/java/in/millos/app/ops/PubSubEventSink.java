package in.millos.app.ops;

import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.google.pubsub.v1.PubsubMessage;
import com.google.protobuf.ByteString;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * GCP: events go to the Pub/Sub topic (and from there to BigQuery and notifications), ordered per mill. Delivery is at least
 * once: a consumer that must not act twice uses the event id attribute.
 */
@Component
@ConditionalOnProperty(name = "millos.events.sink", havingValue = "pubsub")
public class PubSubEventSink implements EventSink {
  private final PubSubTemplate pubsub;
  private final String topic;

  public PubSubEventSink(PubSubTemplate pubsub, @Value("${millos.events.topic}") String topic) { this.pubsub = pubsub; this.topic = topic; }

  @Override public void publish(String eventType, String orderingKey, Map<String, String> attributes, String payloadJson) throws Exception {
    PubsubMessage m = PubsubMessage.newBuilder().setData(ByteString.copyFrom(payloadJson, StandardCharsets.UTF_8))
        .putAllAttributes(attributes).setOrderingKey(orderingKey).build();
    pubsub.publish(topic, m).get(10, TimeUnit.SECONDS);
  }
}
