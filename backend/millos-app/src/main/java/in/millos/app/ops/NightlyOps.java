package in.millos.app.ops;

import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every night on the worker (millos.ops.nightly.enabled): next months' partitions, the integrity report across all
 * mills, then retention. Several
 * workers may be running; a database lock lets exactly one do it. The result is one log line, "millos.integrity status=OK"
 * or "status=FAIL" with each problem, which the log-based alert in monitoring.tf watches.
 */
@Component
@ConditionalOnProperty(name = "millos.ops.nightly.enabled", havingValue = "true")
public class NightlyOps {
  private static final Logger LOG = Logger.getLogger("millos.integrity");
  private final JdbcClient platform;

  public NightlyOps(@Qualifier("platformJdbc") JdbcClient platform) { this.platform = platform; }

  public record Report(boolean ran, List<String> partitionsCreated, List<Map<String, Object>> problems, List<Map<String, Object>> pruned) {
    public boolean ok() { return problems.isEmpty(); }
  }

  @Scheduled(cron = "${millos.ops.nightly.cron:0 30 2 * * *}", zone = "Asia/Kolkata")
  public void nightly() { runOnce(); }

  @Transactional("platformTransactionManager")
  public Report runOnce() {
    boolean mine = Boolean.TRUE.equals(platform.sql("select pg_try_advisory_xact_lock(hashtextextended('millos-nightly-ops', 0))").query(Boolean.class).single());
    if (!mine) { LOG.info("millos.integrity status=SKIPPED reason=another worker is running the nightly checks"); return new Report(false, List.of(), List.of(), List.of()); }
    List<String> partitions = platform.sql("select ops_ensure_partitions(2)").query(String.class).list();
    List<Map<String, Object>> problems = platform.sql("select tenant_id, check_name, detail from ops_integrity_report()").query().listOfRows();
    List<Map<String, Object>> pruned = platform.sql("select table_name, rows from retention_prune(false)").query().listOfRows();
    if (problems.isEmpty()) LOG.info("millos.integrity status=OK pruned=" + pruned + " partitionsCreated=" + partitions);
    else LOG.severe("millos.integrity status=FAIL problems=" + problems.size() + " " + problems + " pruned=" + pruned + " partitionsCreated=" + partitions);
    return new Report(true, partitions, problems, pruned);
  }
}
