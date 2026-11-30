package in.millos.app.ops;

import java.util.Map;
import java.util.logging.Logger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Local and test runs: events are written to the log instead of Pub/Sub. */
@Component
@ConditionalOnProperty(name = "millos.events.sink", havingValue = "log", matchIfMissing = true)
public class LogEventSink implements EventSink {
  private static final Logger LOG = Logger.getLogger("millos.events");
  @Override public void publish(String eventType, String orderingKey, Map<String, String> attributes, String payloadJson) {
    LOG.info(() -> "event " + eventType + " key=" + orderingKey + " " + attributes + " " + payloadJson);
  }
}
