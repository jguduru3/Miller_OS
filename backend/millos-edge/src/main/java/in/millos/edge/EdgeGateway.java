package in.millos.edge;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Mill-side gateway process (a small PC at the weighbridge).
 *  - Reads the indicator over TCP (serial-to-Ethernet), or a built-in simulator when INDICATOR_MODE=sim.
 *  - Serves GET /weight to the weighbridge desk (http://localhost:7070/weight): {"kg":..,"stable":..,"connected":..}.
 *  - GET /weight?token=<gate token id>: when the reading is stable, also returns "reading": a signed, single-use
 *    reading for that token (DEVICE_ID + DEVICE_KEY). The API refuses live weights that are not signed this way.
 *  - Simulator controls: POST /sim/load?kg=28420, POST /sim/unload.
 *  - Drains the durable outbox to the cloud /api/v1/sync/batch with backoff when online.
 * Environment: INDICATOR_MODE (tcp|sim), INDICATOR_HOST, INDICATOR_PORT, HTTP_PORT, DEVICE_ID, DEVICE_KEY, ALLOWED_ORIGIN,
 * HTTP_BIND, OUTBOX_DIR, API_BASE, API_TOKEN.
 * IO glue only; parsing, stability, simulator and outbox rules are unit-tested.
 */
public final class EdgeGateway {
  private final AtomicReference<WeightState> weight = new AtomicReference<>(new WeightState(null, false, false));
  private final IndicatorSimulator simulator = new IndicatorSimulator(System.nanoTime());
  private ReadingSigner signer;
  private boolean simMode;

  public static void main(String[] args) throws Exception { new EdgeGateway().run(); }

  void run() throws Exception {
    ScheduledExecutorService pool = Executors.newScheduledThreadPool(3);
    String key = env("DEVICE_KEY", "");
    if (!key.isEmpty()) signer = new ReadingSigner(env("DEVICE_ID", "WB-1"), ReadingSigner.keyFrom(key));
    else System.out.println("WARNING: DEVICE_KEY not set; readings are unsigned and the API will refuse live weights");
    simMode = "sim".equalsIgnoreCase(env("INDICATOR_MODE", "sim"));
    if (simMode) pool.execute(this::readSimulator);
    else pool.execute(() -> readIndicator(env("INDICATOR_HOST", "127.0.0.1"), Integer.parseInt(env("INDICATOR_PORT", "4001"))));
    startHttp(Integer.parseInt(env("HTTP_PORT", "7070")));
    startUploader(pool);
    System.out.println("MillOS edge gateway on :" + env("HTTP_PORT", "7070") + " mode=" + env("INDICATOR_MODE", "sim"));
  }

  private void startHttp(int port) throws IOException {
    // Bound to localhost by default: only the desk PC itself can ask for (signed) readings.
    HttpServer http = HttpServer.create(new InetSocketAddress(env("HTTP_BIND", "127.0.0.1"), port), 0);
    http.createContext("/weight", ex -> {
      WeightState w = weight.get();
      String q = ex.getRequestURI().getQuery();
      String token = q != null && q.startsWith("token=") ? q.substring(6) : null;
      if (token == null || signer == null || !w.stable() || w.kg() == null || w.kg() <= 0) { respond(ex, 200, w.toJson()); return; }
      try {
        String reading = signer.sign(token, w.kg(), java.time.Instant.now().getEpochSecond()).toJson();
        respond(ex, 200, w.toJson().replaceFirst("}$", ",\"reading\":" + reading + "}"));
      } catch (IllegalArgumentException e) {
        respond(ex, 400, "{\"error\":\"invalid token\"}");
      }
    });
    if (!"sim".equalsIgnoreCase(env("INDICATOR_MODE", "sim"))) {
      // Simulator controls exist only in simulator mode; on a real indicator nobody can fake the platform load.
      http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      http.start();
      return;
    }
    http.createContext("/sim/load", ex -> {
      String q = ex.getRequestURI().getQuery();
      long kg;
      try {
        kg = q != null && q.startsWith("kg=") ? Long.parseLong(q.substring(3)) : 28420;
      } catch (NumberFormatException e) { kg = -1; }
      if (kg <= 0 || kg > 120_000) { respond(ex, 400, "{\"error\":\"kg must be a whole number between 1 and 120000\"}"); return; }
      simulator.load(kg);
      respond(ex, 200, "{\"loading\":" + kg + "}");
    });
    http.createContext("/sim/unload", ex -> { simulator.unload(); respond(ex, 200, "{\"loading\":0}"); });
    http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    http.start();
  }

  private static void respond(HttpExchange ex, int status, String body) throws IOException {
    ex.getResponseHeaders().add("Access-Control-Allow-Origin", env("ALLOWED_ORIGIN", "http://localhost:5173"));
    ex.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    ex.getResponseHeaders().add("Content-Type", "application/json");
    byte[] b = body.getBytes(StandardCharsets.UTF_8);
    if ("OPTIONS".equals(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); ex.close(); return; }
    ex.sendResponseHeaders(status, b.length);
    try (var os = ex.getResponseBody()) { os.write(b); }
  }

  private void readSimulator() {
    IndicatorFrameParser parser = new IndicatorFrameParser();
    StabilityDetector detector = new StabilityDetector(5, 20);
    while (!Thread.currentThread().isInterrupted()) {
      parser.parse(simulator.nextFrame()).ifPresent(r -> publish(detector, r));
      sleep(250);
    }
  }

  private void readIndicator(String host, int port) {
    IndicatorFrameParser parser = new IndicatorFrameParser();
    StabilityDetector detector = new StabilityDetector(5, 20);
    while (!Thread.currentThread().isInterrupted()) {
      try (Socket s = new Socket(host, port); BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII))) {
        for (String line; (line = in.readLine()) != null; ) parser.parse(line).ifPresent(r -> publish(detector, r));
      } catch (IOException e) {
        weight.set(new WeightState(null, false, false));
        sleep(2000);
      }
    }
  }

  private void publish(StabilityDetector detector, Reading r) {
    boolean stable = detector.offer(r);
    weight.set(new WeightState(stable ? detector.stableKg().getAsLong() : r.kg(), stable, true));
  }

  private void startUploader(ScheduledExecutorService pool) throws IOException {
    DurableOutbox outbox = new DurableOutbox(Path.of(env("OUTBOX_DIR", "./outbox")), env("DEVICE_ID", "edge-1"));
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    pool.scheduleWithFixedDelay(() -> {
      var pending = outbox.pending().stream().limit(200).toList();
      if (pending.isEmpty()) return;
      try {
        String body = "{\"commands\":[" + String.join(",", pending.stream()
            .map(c -> c.payload().replaceFirst("^\\{", "{\"idempotencyKey\":\"" + c.idempotencyKey() + "\",")).toList()) + "]}";
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(env("API_BASE", "http://localhost:8080") + "/api/v1/sync/batch"))
            .header("Authorization", "Bearer " + env("API_TOKEN", "")).header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(20)).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 200) {
          for (var c : pending) {
            String k = "\"idempotencyKey\":\"" + c.idempotencyKey() + "\",\"status\":\"";
            if (res.body().contains(k + "APPLIED") || res.body().contains(k + "REJECTED")) outbox.acknowledge(c.sequence());
          }
        }
      } catch (IOException e) {
        // offline: keep everything queued and retry on the next tick
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }, 1, 3, TimeUnit.SECONDS);
  }

  private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
  private static String env(String k, String d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : v; }
}
