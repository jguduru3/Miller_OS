package in.millos.app.ops;

import java.util.Map;

/** Where outbox events go: Pub/Sub on GCP, the log elsewhere. Throws if the event could not be handed over. */
public interface EventSink {
  void publish(String eventType, String orderingKey, Map<String, String> attributes, String payloadJson) throws Exception;
}
