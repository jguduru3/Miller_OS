package in.millos.edge;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class DurableOutboxTest {
  @Test
  void pendingCommandsSurviveARestartAndSequenceKeepsIncreasing() throws Exception {
    Path dir = Files.createTempDirectory("outbox");
    DurableOutbox a = new DurableOutbox(dir, "dev-wb-1");
    long s1 = a.enqueue("{\"type\":\"weighment.gross\",\"kg\":28420}");
    long s2 = a.enqueue("{\"type\":\"weighment.tare\",\"kg\":9610}");
    DurableOutbox b = new DurableOutbox(dir, "dev-wb-1");
    assertEquals(2, b.pending().size());
    assertEquals("dev-wb-1:" + s1, b.pending().get(0).idempotencyKey());
    long s3 = b.enqueue("{\"type\":\"token.exited\"}");
    assertTrue(s3 > s2);
  }

  @Test
  void acknowledgedCommandsAreNotResent() throws Exception {
    Path dir = Files.createTempDirectory("outbox");
    DurableOutbox o = new DurableOutbox(dir, "dev-gate");
    long s1 = o.enqueue("a"); long s2 = o.enqueue("b"); o.enqueue("c");
    o.acknowledge(s1); o.acknowledge(s2);
    DurableOutbox again = new DurableOutbox(dir, "dev-gate");
    assertEquals(1, again.pending().size());
    assertEquals("c", again.pending().get(0).payload());
  }
}
