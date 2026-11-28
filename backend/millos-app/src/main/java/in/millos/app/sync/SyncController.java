package in.millos.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.millos.app.gate.GateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * The edge gateway drains its offline outbox here. Each command is applied in its own transaction, exactly once
 * (deviceId:sequence idempotency key), and the gateway acknowledges only APPLIED or DUPLICATE results.
 */
@RestController
@RequestMapping("/api/v1/sync")
public class SyncController {
  private final GateService gate;
  private final ObjectMapper json;

  public SyncController(GateService gate, ObjectMapper json) { this.gate = gate; this.json = json; }

  public record Command(@NotBlank String idempotencyKey, @NotBlank String type, @NotNull UUID tokenId, @NotNull JsonNode payload) {}
  public record Batch(@NotNull @Size(max = 500) List<@Valid Command> commands) {}
  public record Result(String idempotencyKey, String status, String detail) {}

  @PostMapping("/batch") @PreAuthorize("@perm.can('GATE','CREATE')")
  public List<Result> batch(@Valid @RequestBody Batch batch, Authentication who) {
    List<Result> out = new ArrayList<>();
    for (Command c : batch.commands()) {
      try {
        switch (c.type()) {
          case "weighment" -> gate.weigh(c.tokenId(), json.treeToValue(c.payload(), WeighmentPayload.class).toRequest(), c.idempotencyKey(), who);
          case "exit" -> gate.exit(c.tokenId(), who);
          default -> throw new IllegalArgumentException("Unknown command type " + c.type());
        }
        out.add(new Result(c.idempotencyKey(), "APPLIED", null));
      } catch (in.millos.domain.gate.GateRuleViolation | in.millos.app.gate.GateRepository.TokenNotFound | IllegalArgumentException e) {
        // TokenNotFound will never succeed on retry (wrong or foreign token); RETRY would wedge the edge outbox forever.
        out.add(new Result(c.idempotencyKey(), "REJECTED", e.getMessage()));
      } catch (Exception e) {
        out.add(new Result(c.idempotencyKey(), "RETRY", e.getClass().getSimpleName()));
      }
    }
    return out;
  }
}
