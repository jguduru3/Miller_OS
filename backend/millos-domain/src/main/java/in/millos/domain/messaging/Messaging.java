package in.millos.domain.messaging;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Sending the mill's summaries and alerts through its own provider account.
 * WhatsApp Cloud API: a message a business starts must use a template Meta has approved; the text goes in its body
 * variable {{1}} (WhatsApp allows up to 1,024 characters there and no new lines in a variable, so lines are joined).
 * MSG91 (SMS): Indian bulk SMS must use a DLT-registered template (TRAI); the text goes in its variable.
 */
public final class Messaging {
  private Messaging() {}
  public static final List<String> PROVIDERS = List.of("WHATSAPP_CLOUD", "MSG91");

  public static class MessagingRuleViolation extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public MessagingRuleViolation(String m) { super(m); }
  }

  /** Indian mobile numbers as providers want them: 91 and ten digits. */
  public static List<String> recipients(List<String> raw) {
    if (raw == null || raw.isEmpty()) throw new MessagingRuleViolation("Add at least one mobile number to send to");
    LinkedHashSet<String> out = new LinkedHashSet<>();
    for (String r : raw) {
      String d = r == null ? "" : r.replaceAll("[\\s()+-]", "");
      if (d.matches("0?[6-9]\\d{9}")) d = "91" + d.substring(d.length() - 10);
      if (!d.matches("91[6-9]\\d{9}")) throw new MessagingRuleViolation("'" + r + "' is not an Indian mobile number");
      out.add(d);
    }
    if (out.size() > 10) throw new MessagingRuleViolation("Send to at most 10 numbers");
    return new ArrayList<>(out);
  }

  public static String provider(String p) {
    String v = p == null ? "" : p.trim().toUpperCase(Locale.ROOT);
    if (!PROVIDERS.contains(v)) throw new MessagingRuleViolation("Provider is WHATSAPP_CLOUD (Meta) or MSG91 (SMS)");
    return v;
  }

  /** The text as a template variable: one line, at most the channel's length. */
  public static String variable(String text, String provider) {
    String one = text == null ? "" : text.trim().replaceAll("\\s*\\n+\\s*", " | ").replaceAll("\\s{2,}", " ");
    int max = provider.equals("MSG91") ? 300 : 1000;
    return one.length() <= max ? one : one.substring(0, max - 1) + "…";
  }

  static String json(String s) {
    StringBuilder b = new StringBuilder("\"");
    for (char c : s.toCharArray()) {
      switch (c) {
        case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
        default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
      }
    }
    return b.append('"').toString();
  }

  /** WhatsApp Cloud API: POST {base}/{phoneNumberId}/messages, Authorization: Bearer {token}. */
  public static String whatsappBody(String to, String template, String language, String text) {
    return "{\"messaging_product\":\"whatsapp\",\"to\":" + json(to) + ",\"type\":\"template\",\"template\":{\"name\":" + json(template)
        + ",\"language\":{\"code\":" + json(language == null || language.isBlank() ? "en" : language) + "},\"components\":[{\"type\":\"body\",\"parameters\":[{\"type\":\"text\",\"text\":"
        + json(variable(text, "WHATSAPP_CLOUD")) + "}]}]}}";
  }

  /** MSG91 flow (DLT template): POST {base}/api/v5/flow, header authkey: {key}. */
  public static String msg91Body(String to, String templateId, String text) {
    return "{\"template_id\":" + json(templateId) + ",\"short_url\":\"0\",\"recipients\":[{\"mobiles\":" + json(to) + ",\"var\":" + json(variable(text, "MSG91")) + "}]}";
  }
}
