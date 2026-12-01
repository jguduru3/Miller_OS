package in.millos.app.ops;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes the events the database writes into outbox_event (one per audited change), oldest first, and marks them
 * published. Runs on the worker only (millos.outbox.relay.enabled). Several workers can run at once: SKIP LOCKED gives
 * each a different batch. If publishing fails the batch stops there and is retried, so events stay in order per mill;
 * an event can be published twice if the commit after publishing fails, which is why each carries its id.
 */
@Component
@ConditionalOnProperty(name = "millos.outbox.relay.enabled", havingValue = "true")
public class OutboxRelay {
  private static final Logger LOG = Logger.getLogger("millos.outbox");
  static final int BATCH = 200;
  private final JdbcClient platform;
  private final EventSink sink;

  public OutboxRelay(@Qualifier("platformJdbc") JdbcClient platform, EventSink sink) { this.platform = platform; this.sink = sink; }

  @Scheduled(fixedDelayString = "${millos.outbox.relay.delay-ms:500}")
  public void tick() {
    try { relayOnce(); } catch (RuntimeException e) { LOG.log(Level.WARNING, "outbox relay pass failed; will retry", e); }
  }

  /** One batch; returns how many events were published. */
  @Transactional("platformTransactionManager")
  public int relayOnce() {
    List<Map<String, Object>> batch = platform.sql("""
        select id, tenant_id, aggregate_ref, event_type, payload::text as payload, created_at from outbox_event
        where published_at is null order by id limit ? for update skip locked""").param(BATCH).query().listOfRows();
    List<Long> done = new ArrayList<>();
    for (Map<String, Object> e : batch) {
      String tenant = String.valueOf(e.get("tenant_id"));
      try {
        sink.publish((String) e.get("event_type"), tenant, Map.of("eventId", String.valueOf(e.get("id")), "tenantId", tenant,
            "eventType", (String) e.get("event_type"), "aggregateRef", (String) e.get("aggregate_ref"),
            "createdAt", ((Timestamp) e.get("created_at")).toInstant().toString()), (String) e.get("payload"));
        done.add(((Number) e.get("id")).longValue());
      } catch (Exception ex) {
        LOG.log(Level.WARNING, "could not publish outbox event " + e.get("id") + "; stopping this batch to keep order", ex);
        break;
      }
    }
    if (!done.isEmpty())
      platform.sql("update outbox_event set published_at = now() where id = any(?)").param(done.toArray(new Long[0])).update();
    return done.size();
  }
}
