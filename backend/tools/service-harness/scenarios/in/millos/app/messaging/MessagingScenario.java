package in.millos.app.messaging;

import static in.millos.app.Harness.*;

import com.sun.net.httpserver.HttpServer;
import in.millos.app.audit.AuditService;
import in.millos.app.messaging.MessagingService.ConfigRequest;
import in.millos.domain.messaging.Messaging.MessagingRuleViolation;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Messaging through a stand-in provider (Meta and MSG91 endpoints on a local HTTP server). */
public final class MessagingScenario {
  static final Auth OWNER = new Auth("shalender", "OWNER");
  static final String KEY = "EAAGtestsecretkey-wa-1234", SMSKEY = "msg91-auth-key-9876";

  public static void run() throws Exception {
    System.out.println("\n## WhatsApp and SMS through the mill's own account (real MessagingService, stand-in provider)");
    AtomicReference<String> lastPath = new AtomicReference<>(), lastAuth = new AtomicReference<>(), lastBody = new AtomicReference<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", ex -> {
      lastPath.set(ex.getRequestURI().getPath());
      lastAuth.set(ex.getRequestHeaders().getFirst(ex.getRequestURI().getPath().contains("/flow") ? "authkey" : "Authorization"));
      lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      boolean ok = !ex.getRequestURI().getPath().contains("/flow");          // MSG91 refuses: a wrong key
      byte[] out = (ok ? "{\"messaging_product\":\"whatsapp\",\"messages\":[{\"id\":\"wamid.HBgM123\"}]}" : "{\"type\":\"error\",\"message\":\"Authentication failure\"}").getBytes();
      ex.sendResponseHeaders(ok ? 200 : 401, out.length); ex.getResponseBody().write(out); ex.close();
    });
    server.start();
    String base = "http://127.0.0.1:" + server.getAddress().getPort();
    try {
      JdbcClient jdbc = new JdbcClient();
      byte[] serverKey = new byte[32]; new java.security.SecureRandom().nextBytes(serverKey);
      SecretBox box = new SecretBox(Base64.getEncoder().encodeToString(serverKey));
      MessagingService m = new MessagingService(jdbc, new AuditService(jdbc), box, base, base);
      refused("sending cannot be turned on before an API key is entered", MessagingRuleViolation.class, "API key before",
          () -> m.save(new ConfigRequest("WHATSAPP_CLOUD", true, "123456789012345", "daily_summary", "en", List.of("+91 98480 22338"), "20:00", null), OWNER));
      MessagingService noServerKey = new MessagingService(jdbc, new AuditService(jdbc), new SecretBox(""), base, base);
      refused("a server without its encryption key refuses to keep an API key", MessagingRuleViolation.class, "MILLOS_SECRETS_KEY",
          () -> noServerKey.save(new ConfigRequest("WHATSAPP_CLOUD", true, "123456789012345", "daily_summary", "en", List.of("9848022338"), "20:00", KEY), OWNER));
      Map<String, Object> cfg = tx(() -> m.save(new ConfigRequest("whatsapp_cloud", true, "123456789012345", "daily_summary", "en", List.of("+91 98480 22338", "09876501234"), "19:30", KEY), OWNER));
      ok("settings saved: recipients normalised, key shown only as ••••1234", "1234".equals(cfg.get("keyHint")) && Boolean.TRUE.equals(cfg.get("keySet"))
          && cfg.get("recipients").equals(List.of("919848022338", "919876501234")) && !cfg.toString().contains(KEY));
      byte[] stored = tx(() -> jdbc.sql("select key_cipher from messaging_config where tenant_id = current_tenant()").query(byte[].class).single());
      ok("the key is stored encrypted (not in the clear) and opens with the server key", !new String(stored, StandardCharsets.ISO_8859_1).contains("EAAG") && KEY.equals(box.open(stored)));
      List<Map<String, Object>> sent = tx(() -> m.sendTest(OWNER));
      ok("test message sent to both numbers through the WhatsApp Cloud API", sent.size() == 2 && sent.stream().allMatch(s -> "SENT".equals(s.get("status"))));
      ok("Meta was called at /{phone number id}/messages with the bearer key and the approved template",
          "/123456789012345/messages".equals(lastPath.get()) && ("Bearer " + KEY).equals(lastAuth.get()) && lastBody.get().contains("\"name\":\"daily_summary\"") && lastBody.get().contains("\"to\":\"919876501234\""));
      tx(() -> m.sendDaily(null, p -> "Demo Mill — 01 Dec\nTrucks in: 12\nDispatched: 40 MT", "scheduler"));
      ok("the daily summary goes as one line in the template variable", lastBody.get().contains("Demo Mill — 01 Dec | Trucks in: 12 | Dispatched: 40 MT"));
      ok("each message logged with Meta's message id", tx(() -> jdbc.sql("select count(*) from message_log where tenant_id = current_tenant() and status = 'SENT' and provider_ref = 'wamid.HBgM123'").query(Long.class).single()) >= 4);
      // Switch to MSG91 without re-entering a key: the WhatsApp key stays (a new key replaces it only when given).
      tx(() -> m.save(new ConfigRequest("MSG91", true, null, "64f0a1b2c3d4", "en", List.of("9848022338"), "20:00", SMSKEY), OWNER));
      List<Map<String, Object>> sms = tx(() -> m.sendTest(OWNER));
      ok("a provider's refusal is shown and logged as failed with its reason", "FAILED".equals(sms.get(0).get("status")) && Integer.valueOf(401).equals(sms.get(0).get("httpStatus"))
          && String.valueOf(sms.get(0).get("error")).contains("Authentication failure") && SMSKEY.equals(lastAuth.get()) && "/api/v5/flow".equals(lastPath.get()));
      // The scheduled daily send: once a day per mill, only when due.
      tx(() -> m.save(new ConfigRequest("WHATSAPP_CLOUD", true, "123456789012345", "daily_summary", "en", List.of("9848022338"), "00:00", KEY), OWNER));
      tx(() -> jdbc.sql("insert into message_log(tenant_id, kind, provider, recipient, status, text_sent, sent_by) values (current_tenant(), 'TEST', 'X', '9', 'SENT', 't', 't')").update());
      java.util.UUID me = tx(() -> jdbc.sql("select current_tenant()").query(java.util.UUID.class).single());
      boolean alreadyToday = tx(() -> jdbc.sql("select count(*) from message_log where tenant_id = current_tenant() and kind = 'DAILY' and (sent_at at time zone 'Asia/Kolkata')::date = (now() at time zone 'Asia/Kolkata')::date").query(Long.class).single()) > 0;
      int first = tx(() -> m.sendDueDaily(me, p -> "Daily summary")).size(), second = tx(() -> m.sendDueDaily(me, p -> "Daily summary")).size();
      ok("the scheduled daily summary goes once a day (" + (alreadyToday ? "already sent today above, so skipped" : "sent, then skipped") + ")", (alreadyToday ? first == 0 : first == 1) && second == 0);
      ok("the log lists both", tx(() -> m.log()).stream().map(r -> r.get("status")).distinct().count() == 2);
      boolean changed;
      try { owner("update message_log set status = 'SENT' where status = 'FAILED'"); changed = true; } catch (RuntimeException e) { changed = false; }
      ok("the message log cannot be altered", !changed);
      refused("a non-Indian number is refused", MessagingRuleViolation.class, "not an Indian mobile",
          () -> m.save(new ConfigRequest("MSG91", true, null, "64f0a1b2c3d4", "en", List.of("+44 7700 900123"), "20:00", null), OWNER));
    } finally { server.stop(0); }
  }
}
