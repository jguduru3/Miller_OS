package in.millos.app.ops;

import static in.millos.app.Harness.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The outbox relay, the nightly integrity and retention job, and the startup guard, as the worker runs them (millos_platform). */
public final class OpsScenario {
  /** A sink that records what it was given and can be told to fail after a number of events. */
  static final class Recording implements EventSink {
    final List<Map<String, String>> got = new ArrayList<>();
    int failAt = Integer.MAX_VALUE;
    @Override public void publish(String type, String key, Map<String, String> attrs, String payload) throws Exception {
      if (got.size() == failAt) { failAt = Integer.MAX_VALUE; throw new Exception("Pub/Sub briefly unavailable"); }
      got.add(attrs);
    }
  }

  public static void run() {
    System.out.println("\n## Operations (real OutboxRelay, NightlyOps, StartupGuard)");
    JdbcClient jdbc = new JdbcClient();
    long pending = platformTx(() -> jdbc.sql("select count(*) from outbox_event where published_at is null").query(Long.class).single());
    ok("earlier scenarios left " + pending + " unpublished events (nothing published them before this module)", pending > 0);

    Recording sink = new Recording();
    sink.failAt = 5;
    OutboxRelay relay = new OutboxRelay(jdbc, sink);
    int first = platformTx(relay::relayOnce);
    ok("Pub/Sub fails once on the 6th event: the first 5 are marked published, the rest wait in order", first == 5
        && platformTx(() -> jdbc.sql("select count(*) from outbox_event where published_at is null").query(Long.class).single()) == pending - 5);
    int total = first;
    for (int i = 0; i < 1000 && total < pending; i++) total += platformTx(relay::relayOnce);
    ok("then the relay catches up across all mills: " + total + " events, none left", total == pending
        && platformTx(() -> jdbc.sql("select count(*) from outbox_event where published_at is null").query(Long.class).single()) == 0);
    List<Long> ids = sink.got.stream().map(a -> Long.valueOf(a.get("eventId"))).toList();
    ok("published oldest first, each once, with event id, mill and type attached", ids.equals(ids.stream().sorted().toList()) && ids.stream().distinct().count() == ids.size()
        && sink.got.stream().allMatch(a -> a.get("tenantId") != null && a.get("eventType") != null));

    NightlyOps nightly = new NightlyOps(jdbc);
    NightlyOps.Report r = platformTx(nightly::runOnce);
    ok("nightly checks run across all mills and find nothing wrong" + (r.ok() ? "" : ": " + r.problems()), r.ran() && r.ok());
    ok("nightly creates next months' partitions once: " + r.partitionsCreated(), r.partitionsCreated().size() == 4
        && platformTx(nightly::runOnce).partitionsCreated().isEmpty());
    NightlyOps.Report[] second = new NightlyOps.Report[1];
    platformTx(() -> {
      jdbc.sql("select pg_advisory_xact_lock(hashtextextended('millos-nightly-ops', 0))").query().singleRow();
      Thread t = new Thread(() -> second[0] = platformTx(nightly::runOnce));
      t.start();
      try { t.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
      return null;
    });
    ok("a second worker at the same moment skips instead of running twice", second[0] != null && !second[0].ran());

    ok("startup guard: 'local' profile on Cloud Run refused", !StartupGuard.problems(Set.of("local"), Map.of("K_SERVICE", "millos-api")).isEmpty());
    ok("startup guard: Cloud Run without the 'gcp' profile refused", !StartupGuard.problems(Set.of(), Map.of("K_SERVICE", "millos-api")).isEmpty());
    ok("startup guard: production setup and a developer laptop both start", StartupGuard.problems(Set.of("gcp"), Map.of("K_SERVICE", "millos-api")).isEmpty()
        && StartupGuard.problems(Set.of("local"), Map.of()).isEmpty());
  }
}
