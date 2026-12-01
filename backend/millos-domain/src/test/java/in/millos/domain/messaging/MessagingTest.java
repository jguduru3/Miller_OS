package in.millos.domain.messaging;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class MessagingTest {
  @Test
  void indianMobilesNormalised() {
    assertEquals(List.of("919848022338", "919876501234"), Messaging.recipients(List.of("+91 98480 22338", "09876501234", "919848022338")));
    assertThrows(Messaging.MessagingRuleViolation.class, () -> Messaging.recipients(List.of("12345")));
    assertThrows(Messaging.MessagingRuleViolation.class, () -> Messaging.recipients(List.of()));
  }

  @Test
  void requestBodies() {
    String w = Messaging.whatsappBody("919848022338", "daily_summary", null, "Demo Mill — 01 Dec\nTrucks in: 12\nDispatched: \"40 MT\"");
    assertTrue(w.contains("\"type\":\"template\"") && w.contains("\"name\":\"daily_summary\"") && w.contains("\"code\":\"en\""));
    assertTrue(w.contains("Demo Mill — 01 Dec | Trucks in: 12 | Dispatched: \\\"40 MT\\\""), w);   // one line, quotes escaped
    String m = Messaging.msg91Body("919848022338", "64f0a1b2c3", "x".repeat(400));
    assertTrue(m.contains("\"template_id\":\"64f0a1b2c3\"") && m.contains("\"mobiles\":\"919848022338\""));
    assertEquals(300, Messaging.variable("x".repeat(400), "MSG91").length());
    assertEquals("MSG91", Messaging.provider(" msg91 "));
    assertThrows(Messaging.MessagingRuleViolation.class, () -> Messaging.provider("TELEGRAM"));
  }
}
