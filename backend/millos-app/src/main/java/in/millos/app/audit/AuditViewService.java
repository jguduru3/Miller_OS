package in.millos.app.audit;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading the mill's audit trail: newest first, filtered by period, person, kind of action and text, paged by sequence;
 * and checking the hash chain, so a changed or removed entry shows as broken at its sequence number.
 */
@Service
public class AuditViewService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;

  public AuditViewService(JdbcClient jdbc) { this.jdbc = jdbc; }

  public record Query(LocalDate from, LocalDate to, String actor, String action, String text, Long beforeSeq, Integer limit) {}

  private static String like(String s) { return "%" + s.trim().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"; }

  @Transactional(readOnly = true)
  public Map<String, Object> entries(Query q) {
    int limit = q.limit() == null ? 100 : Math.max(1, Math.min(500, q.limit()));
    StringBuilder sql = new StringBuilder("""
        select seq, created_at as at, actor, action, reference, before_value as "before", after_value as "after", reason
        from audit_log where tenant_id = current_tenant()""");
    List<Object> args = new ArrayList<>();
    if (q.from() != null) { sql.append(" and created_at >= ?"); args.add(Timestamp.from(q.from().atStartOfDay(INDIA).toInstant())); }
    if (q.to() != null) { sql.append(" and created_at < ?"); args.add(Timestamp.from(q.to().plusDays(1).atStartOfDay(INDIA).toInstant())); }
    if (q.actor() != null && !q.actor().isBlank()) { sql.append(" and lower(actor) like ?"); args.add(like(q.actor())); }
    if (q.action() != null && !q.action().isBlank()) { sql.append(" and action like ?"); args.add(q.action().trim().toLowerCase().replace("%", "") + "%"); }
    if (q.text() != null && !q.text().isBlank()) {
      sql.append(" and (lower(coalesce(reference,'')) like ? or lower(coalesce(before_value,'')) like ? or lower(coalesce(after_value,'')) like ? or lower(coalesce(reason,'')) like ?)");
      String t = like(q.text()); args.add(t); args.add(t); args.add(t); args.add(t);
    }
    if (q.beforeSeq() != null) { sql.append(" and seq < ?"); args.add(q.beforeSeq()); }
    sql.append(" order by seq desc limit ?"); args.add(limit + 1);
    List<Map<String, Object>> rows = jdbc.sql(sql.toString()).params(args.toArray()).query().listOfRows();
    boolean more = rows.size() > limit;
    if (more) rows = rows.subList(0, limit);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("entries", rows);
    out.put("nextBeforeSeq", more ? rows.get(rows.size() - 1).get("seq") : null);
    return out;
  }

  /** The hash chain checked from the first entry: verified, how many entries, and the first broken sequence if any. */
  @Transactional(readOnly = true)
  public Map<String, Object> verify() {
    Long broken = jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional().orElse(null);
    long count = jdbc.sql("select count(*) from audit_log where tenant_id = current_tenant()").query(Long.class).single();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("verified", broken == null); out.put("entries", count); out.put("brokenAt", broken);
    return out;
  }

  /** Kinds of action in the trail (the part before the first dot), with counts, for the filter. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> kinds() {
    return jdbc.sql("""
        select split_part(action, '.', 1) as kind, count(*) as entries from audit_log where tenant_id = current_tenant()
        group by 1 order by 1""").query().listOfRows();
  }
}
