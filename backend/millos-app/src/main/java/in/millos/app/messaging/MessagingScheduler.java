package in.millos.app.messaging;

import in.millos.app.reports.ReportsService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** In the worker: every 10 minutes, sends the daily summary of each mill whose time has come (once a day per mill). */
@Component
@ConditionalOnProperty(name = "millos.messaging.scheduler.enabled", havingValue = "true")
public class MessagingScheduler {
  private static final Logger LOG = Logger.getLogger("millos.messaging");
  private final JdbcClient platform;
  private final MessagingService messaging;
  private final ReportsService reports;

  public MessagingScheduler(@Qualifier("platformJdbc") JdbcClient platform, MessagingService messaging, ReportsService reports) {
    this.platform = platform; this.messaging = messaging; this.reports = reports;
  }

  @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Kolkata")
  public void run() {
    List<UUID> due = platform.sql("select tenant_id from messaging_config where enabled and key_cipher is not null and daily_at <= (now() at time zone 'Asia/Kolkata')::time")
        .query(UUID.class).list();
    for (UUID t : due) {
      try {
        int sent = messaging.sendDueDaily(t, p -> reports.daily(p, LocalDate.now(ZoneId.of("Asia/Kolkata"))).text()).size();
        if (sent > 0) LOG.info("millos.messaging daily tenant=" + t + " messages=" + sent);
      } catch (RuntimeException e) { LOG.warning("millos.messaging daily tenant=" + t + " failed: " + e.getMessage()); }
    }
  }
}
