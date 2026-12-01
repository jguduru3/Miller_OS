package in.millos.app.messaging;

import in.millos.app.audit.AuditService;
import in.millos.domain.messaging.Messaging;
import in.millos.domain.messaging.Messaging.MessagingRuleViolation;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Array;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * WhatsApp (Meta Cloud API) and SMS (MSG91) through the mill's own account: settings with a write-only API key, a test
 * message, the daily summary (on demand and at the mill's chosen time) and a log of every message sent or failed.
 */
@Service
public class MessagingService {
  static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private final JdbcClient jdbc;
  private final AuditService audit;
  private final SecretBox box;
  private final String whatsappBase, msg91Base;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  public MessagingService(JdbcClient jdbc, AuditService audit, SecretBox box,
                          @Value("${millos.messaging.whatsapp-base:https://graph.facebook.com/v21.0}") String whatsappBase,
                          @Value("${millos.messaging.msg91-base:https://control.msg91.com}") String msg91Base) {
    this.jdbc = jdbc; this.audit = audit; this.box = box; this.whatsappBase = whatsappBase; this.msg91Base = msg91Base;
  }

  public record ConfigRequest(String provider, Boolean enabled, String senderId, String template, String language, List<String> recipients, String dailyAt, String apiKey) {}

  static List<String> list(Object a) { try { return a == null ? List.of() : Arrays.asList((String[]) ((Array) a).getArray()); } catch (java.sql.SQLException e) { throw new IllegalStateException(e); } }

  /** The settings as anyone with the page sees them: never the key, only whether one is set and its last four characters. */
  @Transactional(readOnly = true)
  public Map<String, Object> config() {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("serverCanKeepKeys", box.ready());
    jdbc.sql("select provider, enabled, sender_id, template, language, recipients, daily_at, key_hint, key_cipher is not null as key_set, updated_by, updated_at from messaging_config where tenant_id = current_tenant()")
        .query().listOfRows().stream().findFirst().ifPresent(r -> {
          out.put("provider", r.get("provider")); out.put("enabled", r.get("enabled")); out.put("senderId", r.get("sender_id")); out.put("template", r.get("template"));
          out.put("language", r.get("language")); out.put("recipients", list(r.get("recipients"))); out.put("dailyAt", r.get("daily_at").toString().substring(0, 5));
          out.put("keySet", r.get("key_set")); out.put("keyHint", r.get("key_hint")); out.put("updatedBy", r.get("updated_by")); out.put("updatedAt", r.get("updated_at"));
        });
    return out;
  }

  @Transactional
  public Map<String, Object> save(ConfigRequest r, Authentication who) {
    String provider = Messaging.provider(r.provider());
    List<String> to = Messaging.recipients(r.recipients());
    if (r.template() == null || r.template().isBlank())
      throw new MessagingRuleViolation(provider.equals("MSG91") ? "Give the DLT template ID from MSG91" : "Give the name of your WhatsApp template approved by Meta");
    if (provider.equals("WHATSAPP_CLOUD") && (r.senderId() == null || !r.senderId().trim().matches("\\d{6,20}")))
      throw new MessagingRuleViolation("Give the WhatsApp phone number ID (digits, from Meta's WhatsApp Manager)");
    LocalTime at;
    try { at = LocalTime.parse(r.dailyAt() == null || r.dailyAt().isBlank() ? "20:00" : r.dailyAt().trim()); } catch (RuntimeException e) { throw new MessagingRuleViolation("Daily time is HH:MM, for example 20:00"); }
    boolean newKey = r.apiKey() != null && !r.apiKey().isBlank();
    boolean hadKey = jdbc.sql("select count(*) from messaging_config where tenant_id = current_tenant() and key_cipher is not null").query(Long.class).single() > 0;
    if (Boolean.TRUE.equals(r.enabled()) && !newKey && !hadKey) throw new MessagingRuleViolation("Enter the API key before turning sending on");
    byte[] cipher = null; String hint = null;
    if (newKey) {
      if (!box.ready()) throw new MessagingRuleViolation("This server is not set up to keep API keys safely; ask the platform team to set MILLOS_SECRETS_KEY");
      String k = r.apiKey().trim();
      cipher = box.seal(k); hint = k.length() >= 4 ? k.substring(k.length() - 4) : k;
    }
    String recipients = "{" + String.join(",", to) + "}";
    jdbc.sql("""
        insert into messaging_config(tenant_id, provider, enabled, sender_id, template, language, recipients, daily_at, key_cipher, key_hint, updated_by)
        values (current_tenant(), ?, ?, ?, ?, ?, ?::text[], ?::time, ?, ?, ?)
        on conflict (tenant_id) do update set provider = excluded.provider, enabled = excluded.enabled, sender_id = excluded.sender_id, template = excluded.template,
          language = excluded.language, recipients = excluded.recipients, daily_at = excluded.daily_at,
          key_cipher = coalesce(excluded.key_cipher, messaging_config.key_cipher), key_hint = coalesce(excluded.key_hint, messaging_config.key_hint),
          updated_by = excluded.updated_by, updated_at = now()""")
        .params(provider, Boolean.TRUE.equals(r.enabled()), blank(r.senderId()), r.template().trim(), r.language() == null || r.language().isBlank() ? "en" : r.language().trim(),
            recipients, at.toString(), cipher, hint, who.getName()).update();
    audit.record(who.getName(), "messaging.settings", provider, null, (Boolean.TRUE.equals(r.enabled()) ? "on" : "off") + " · " + to.size() + " numbers" + (newKey ? " · new API key" : ""), null);
    return config();
  }

  /** Sends text to every recipient; each attempt (sent or failed) is logged. */
  List<Map<String, Object>> send(String kind, String text, String by) {
    Map<String, Object> c = jdbc.sql("select provider, sender_id, template, language, recipients, key_cipher from messaging_config where tenant_id = current_tenant()")
        .query().listOfRows().stream().findFirst().orElseThrow(() -> new MessagingRuleViolation("Set up messaging first"));
    if (c.get("key_cipher") == null) throw new MessagingRuleViolation("Enter the API key first");
    String key = box.open((byte[]) c.get("key_cipher")), provider = (String) c.get("provider");
    List<Map<String, Object>> results = new ArrayList<>();
    for (String to : list(c.get("recipients"))) {
      HttpRequest.Builder req;
      String body;
      if (provider.equals("WHATSAPP_CLOUD")) {
        body = Messaging.whatsappBody(to, (String) c.get("template"), (String) c.get("language"), text);
        req = HttpRequest.newBuilder(URI.create(whatsappBase + "/" + c.get("sender_id") + "/messages")).header("Authorization", "Bearer " + key);
      } else {
        body = Messaging.msg91Body(to, (String) c.get("template"), text);
        req = HttpRequest.newBuilder(URI.create(msg91Base + "/api/v5/flow")).header("authkey", key);
      }
      Integer status = null; String ref = null, error = null;
      try {
        HttpResponse<String> res = http.send(req.header("Content-Type", "application/json").timeout(Duration.ofSeconds(20))
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        status = res.statusCode();
        String b = res.body() == null ? "" : res.body();
        if (status >= 200 && status < 300) { java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"(?:id|request_id)\"\\s*:\\s*\"([^\"]+)\"").matcher(b); ref = m.find() ? m.group(1) : null; }
        else error = b.length() > 500 ? b.substring(0, 500) : b;
      } catch (Exception e) { error = e.getClass().getSimpleName() + ": " + e.getMessage(); }
      String outcome = error == null ? "SENT" : "FAILED";
      jdbc.sql("insert into message_log(tenant_id, kind, provider, recipient, status, http_status, provider_ref, error, text_sent, sent_by) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?)")
          .params(kind, provider, to, outcome, status, ref, error, Messaging.variable(text, provider), by).update();
      Map<String, Object> r = new LinkedHashMap<>(); r.put("to", to); r.put("status", outcome); r.put("httpStatus", status); r.put("error", error);
      results.add(r);
    }
    return results;
  }

  @Transactional
  public List<Map<String, Object>> sendTest(Authentication who) {
    String mill = jdbc.sql("select name from tenant where id = current_tenant()").query(String.class).single();
    return send("TEST", "MillOS test message for " + mill + " at " + ZonedDateTime.now(INDIA).toLocalTime().withNano(0).withSecond(0), who.getName());
  }

  /** Today's daily summary for a plant, made by the reports module (the same text owners copy to WhatsApp). */
  @Transactional
  public List<Map<String, Object>> sendDaily(UUID plantId, Function<UUID, String> summary, String by) {
    return send("DAILY", summary.apply(plantId), by);
  }

  /**
   * The scheduled daily summary for one mill: sent only if sending is on, the mill's time has passed and nothing was sent
   * as DAILY today (India time); a row lock on the mill's settings keeps two workers from both sending.
   */
  @Transactional
  public List<Map<String, Object>> sendDueDaily(UUID tenant, Function<UUID, String> summary) {
    jdbc.sql("select set_config('app.tenant_id', ?, true)").param(tenant.toString()).query().listOfRows();
    boolean due = jdbc.sql("""
        select count(*) from messaging_config c where c.tenant_id = current_tenant() and c.enabled and c.key_cipher is not null
          and c.daily_at <= (now() at time zone 'Asia/Kolkata')::time
          and not exists (select 1 from message_log l where l.tenant_id = c.tenant_id and l.kind = 'DAILY'
                          and (l.sent_at at time zone 'Asia/Kolkata')::date = (now() at time zone 'Asia/Kolkata')::date)""")
        .query(Long.class).single() > 0;
    if (!due) return List.of();
    jdbc.sql("select tenant_id from messaging_config where tenant_id = current_tenant() for update").query().listOfRows();
    if (jdbc.sql("select count(*) from message_log where tenant_id = current_tenant() and kind = 'DAILY' and (sent_at at time zone 'Asia/Kolkata')::date = (now() at time zone 'Asia/Kolkata')::date")
        .query(Long.class).single() > 0) return List.of();
    UUID plant = jdbc.sql("select id from plant where tenant_id = current_tenant() order by code limit 1").query(UUID.class).optional().orElse(null);
    if (plant == null) return List.of();
    return send("DAILY", summary.apply(plant), "scheduler");
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> log() {
    return jdbc.sql("select kind, provider, recipient, status, http_status, provider_ref, error, text_sent, sent_by, sent_at from message_log where tenant_id = current_tenant() order by id desc limit 100")
        .query().listOfRows();
  }

  static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
