package in.millos.app.sales;

import in.millos.app.sales.NotesService.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Credit and debit notes: sales asks, owner or mill manager issues or rejects. */
@RestController
@RequestMapping("/api/v1/sales")
public class NotesController {
  private final NotesService n;
  public NotesController(NotesService n) { this.n = n; }

  @GetMapping("/invoices/{dispatchId}/for-note") @PreAuthorize("@perm.can('SALES','VIEW')")
  public Map<String, Object> invoice(@PathVariable UUID dispatchId) { return n.invoice(dispatchId); }

  @GetMapping("/plants/{plantId}/notes") @PreAuthorize("@perm.can('SALES','VIEW')")
  public List<Map<String, Object>> notes(@PathVariable UUID plantId) { return n.notes(plantId); }

  @PostMapping("/notes") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('SALES','CREATE')")
  public Map<String, Object> request(@RequestBody NoteRequest b, Authentication who) { return n.request(b, who); }

  @PostMapping("/notes/{id}/decision") @PreAuthorize("@perm.can('SALES','APPROVE')")
  public Map<String, Object> decide(@PathVariable UUID id, @RequestBody Decision b, Authentication who) { return n.decide(id, b, who); }
}
