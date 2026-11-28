package in.millos.edge;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Crash-safe queue of commands made at the mill while the cloud is unreachable.
 * Append-only journal with fsync per write; sequence numbers never repeat across restarts,
 * so deviceId:sequence is a stable idempotency key for the server.
 */
public final class DurableOutbox {
  private final Path journal;
  private final String deviceId;
  private final Map<Long, OutboxCommand> pending = new LinkedHashMap<>();
  private long lastSequence;

  public DurableOutbox(Path dir, String deviceId) throws IOException {
    Files.createDirectories(dir);
    this.deviceId = deviceId;
    this.journal = dir.resolve(deviceId + ".journal");
    if (Files.exists(journal)) {
      for (String line : Files.readAllLines(journal, StandardCharsets.UTF_8)) {
        String[] f = line.split("\t", 3);
        if (f.length < 2) continue;
        long seq = Long.parseLong(f[1]);
        lastSequence = Math.max(lastSequence, seq);
        if ("E".equals(f[0]) && f.length == 3) pending.put(seq, command(seq, new String(Base64.getDecoder().decode(f[2]), StandardCharsets.UTF_8)));
        else if ("A".equals(f[0])) pending.remove(seq);
      }
    }
  }

  public synchronized long enqueue(String payload) throws IOException {
    long seq = ++lastSequence;
    write("E\t" + seq + "\t" + Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8)));
    pending.put(seq, command(seq, payload));
    return seq;
  }

  public synchronized void acknowledge(long sequence) throws IOException {
    if (pending.remove(sequence) != null) write("A\t" + sequence);
  }

  public synchronized List<OutboxCommand> pending() { return new ArrayList<>(pending.values()); }

  private OutboxCommand command(long seq, String payload) { return new OutboxCommand(seq, deviceId + ":" + seq, payload); }

  private void write(String line) throws IOException {
    try (FileChannel ch = FileChannel.open(journal, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
      ch.write(ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8)));
      ch.force(true);
    }
  }
}
