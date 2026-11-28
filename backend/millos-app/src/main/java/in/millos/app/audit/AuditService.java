package in.millos.app.audit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes to the database's hash-chained audit trail inside the caller's transaction (MANDATORY), so an action and its audit commit together. */
@Service
public class AuditService {
  private final JdbcClient jdbc;
  public AuditService(JdbcClient jdbc) { this.jdbc = jdbc; }

  @Transactional(propagation = Propagation.MANDATORY)
  public long record(String actor, String action, String reference, String before, String after, String reason) {
    return jdbc.sql("select audit_append(?, ?, ?, ?, ?, ?)").params(actor, action, reference, before, after, reason).query(Long.class).single();
  }
}
