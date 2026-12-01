package in.millos.app.production;

import in.millos.app.audit.AuditService;
import in.millos.domain.production.Planning;
import in.millos.domain.production.Planning.PlanRuleViolation;
import in.millos.domain.production.Planning.Result;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production plans by day, shift and variety, with what was milled: the milling lots of that variety opened during the
 * shift (paddy in, head rice out), and how the shift went against the plan.
 */
@Service
public class PlanService {
  private final JdbcClient jdbc;
  private final AuditService audit;
  public PlanService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public record PlanRequest(UUID id, UUID plantId, LocalDate date, String shift, String variety, BigDecimal plannedPaddyMt,
                            BigDecimal targetYieldPct, String line, String note) {}

  ZonedDateTime now() { return ZonedDateTime.now(Planning.INDIA); }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> plans(UUID plantId, LocalDate from, LocalDate to) {
    if (to.isBefore(from) || from.plusDays(62).isBefore(to)) throw new PlanRuleViolation("Choose up to two months");
    ZonedDateTime now = now();
    return jdbc.sql("""
        select p.id, p.plan_date, p.shift, p.variety, p.planned_paddy_mt, p.target_yield_pct, p.line, p.note, p.created_by,
               coalesce(sum(o.kg) filter (where o.fraction = 'INPUT'), 0) / 1000 as actual_paddy_mt,
               coalesce(sum(o.kg) filter (where o.fraction = 'HEAD_RICE'), 0) / 1000 as actual_head_rice_mt,
               count(distinct l.id) as lots
        from production_plan p
        left join production_lot l on l.plant_id = p.plant_id and l.kind = 'MILLING' and upper(trim(l.variety)) = upper(trim(p.variety))
             and l.opened_at >= plan_shift_end(p.plan_date, p.shift) - interval '8 hours' and l.opened_at < plan_shift_end(p.plan_date, p.shift)
        left join lot_output o on o.lot_id = l.id
        where p.plant_id = ? and p.plan_date between ? and ?
        group by p.id order by p.plan_date, p.shift, p.variety""")
        .params(plantId, Date.valueOf(from), Date.valueOf(to)).query().listOfRows().stream().map(r -> {
          Map<String, Object> m = new LinkedHashMap<>(r);
          LocalDate day = ((Date) r.get("plan_date")).toLocalDate();
          Result res = Planning.assess(day, (String) r.get("shift"), now, (BigDecimal) r.get("planned_paddy_mt"), (BigDecimal) r.get("target_yield_pct"),
              (BigDecimal) r.get("actual_paddy_mt"), (BigDecimal) r.get("actual_head_rice_mt"));
          m.put("plan_date", day.toString());
          m.put("status", res.status().name()); m.put("adherence_pct", res.adherencePct()); m.put("yield_pct", res.yieldPct()); m.put("yield_low", res.yieldLow());
          m.put("editable", now.isBefore(Planning.shiftEnd(day, (String) r.get("shift"))));
          return m;
        }).toList();
  }

  @Transactional
  public Map<String, Object> save(PlanRequest r, Authentication who) {
    if (r.id() != null) {   // an existing plan whose shift has ended stays as planned, whatever the change asks for
      Map<String, Object> old = jdbc.sql("select plan_date, shift from production_plan where id = ?").param(r.id()).query().listOfRows()
          .stream().findFirst().orElseThrow(() -> new PlanRuleViolation("No such plan"));
      if (!now().isBefore(Planning.shiftEnd(((Date) old.get("plan_date")).toLocalDate(), (String) old.get("shift"))))
        throw new PlanRuleViolation("This plan's shift has ended; it stays as it was planned");
    }
    String shift = r.shift() == null ? "" : r.shift().trim().toUpperCase(Locale.ROOT);
    String variety = r.variety() == null ? null : r.variety().trim().toUpperCase(Locale.ROOT);
    Planning.requirePlan(shift, variety, r.plannedPaddyMt(), r.targetYieldPct());
    if (r.date() == null) throw new PlanRuleViolation("Give the day");
    if (!now().isBefore(Planning.shiftEnd(r.date(), shift))) throw new PlanRuleViolation("Shift " + shift + " on " + r.date() + " has already ended; plan a shift that is still to come or running");
    if (r.date().isAfter(now().toLocalDate().plusDays(60))) throw new PlanRuleViolation("Plan up to 60 days ahead");
    if (r.id() == null) {
      if (jdbc.sql("select count(*) from production_plan where plant_id = ? and plan_date = ? and shift = ? and upper(variety) = ?")
          .params(r.plantId(), Date.valueOf(r.date()), shift, variety).query(Long.class).single() > 0)
        throw new PlanRuleViolation("Shift " + shift + " on " + r.date() + " already has a plan for " + variety + "; change that one");
      UUID id = jdbc.sql("""
          insert into production_plan(tenant_id, plant_id, plan_date, shift, variety, planned_paddy_mt, target_yield_pct, line, note, created_by)
          values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
          .params(r.plantId(), Date.valueOf(r.date()), shift, variety, r.plannedPaddyMt(), r.targetYieldPct(), blank(r.line()), blank(r.note()), who.getName()).query(UUID.class).single();
      audit.record(who.getName(), "production.plan", r.date() + " " + shift + " " + variety, null, r.plannedPaddyMt() + " MT at " + r.targetYieldPct() + "%", null);
      return Map.of("id", id);
    }
    Map<String, Object> before = jdbc.sql("select plan_date, shift, planned_paddy_mt, target_yield_pct from production_plan where id = ?").param(r.id()).query().listOfRows()
        .stream().findFirst().orElseThrow(() -> new PlanRuleViolation("No such plan"));
    if (!now().isBefore(Planning.shiftEnd(((Date) before.get("plan_date")).toLocalDate(), (String) before.get("shift"))))
      throw new PlanRuleViolation("This plan's shift has ended; it stays as it was planned");
    jdbc.sql("""
        update production_plan set plan_date = ?, shift = ?, variety = ?, planned_paddy_mt = ?, target_yield_pct = ?, line = ?, note = ?, updated_by = ?, updated_at = now()
        where id = ?""").params(Date.valueOf(r.date()), shift, variety, r.plannedPaddyMt(), r.targetYieldPct(), blank(r.line()), blank(r.note()), who.getName(), r.id()).update();
    audit.record(who.getName(), "production.plan", r.date() + " " + shift + " " + variety, before.get("planned_paddy_mt") + " MT at " + before.get("target_yield_pct") + "%",
        r.plannedPaddyMt() + " MT at " + r.targetYieldPct() + "%", null);
    return Map.of("id", r.id());
  }

  @Transactional
  public void delete(UUID id, Authentication who) {
    Map<String, Object> p = jdbc.sql("select plan_date, shift, variety from production_plan where id = ?").param(id).query().listOfRows()
        .stream().findFirst().orElseThrow(() -> new PlanRuleViolation("No such plan"));
    if (!now().isBefore(Planning.shiftEnd(((Date) p.get("plan_date")).toLocalDate(), (String) p.get("shift"))))
      throw new PlanRuleViolation("This plan's shift has ended; it stays as it was planned");
    jdbc.sql("delete from production_plan where id = ?").param(id).update();
    audit.record(who.getName(), "production.plan.remove", p.get("plan_date") + " " + p.get("shift") + " " + p.get("variety"), null, null, null);
  }

  static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
