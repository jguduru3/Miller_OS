package in.millos.app.labour;

import in.millos.app.labour.LabourService.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Labour: roster, attendance, piece work, advances, wage sheets. Hiring and approving pay are for owner and mill manager. */
@RestController
@RequestMapping("/api/v1/labour")
public class LabourController {
  private final LabourService l;
  public LabourController(LabourService l) { this.l = l; }

  public record NoteBody(String note) {}

  @GetMapping("/plants/{plantId}/roster") @PreAuthorize("@perm.can('LABOUR','VIEW')")
  public Map<String, Object> roster(@PathVariable UUID plantId) { return l.roster(plantId); }

  @PostMapping("/gangs") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('LABOUR','APPROVE')")
  public Map<String, Object> gang(@RequestBody GangRequest b, Authentication who) { return l.addGang(b, who); }

  @PostMapping("/workers") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('LABOUR','APPROVE')")
  public Map<String, Object> worker(@RequestBody WorkerRequest b, Authentication who) { return l.addWorker(b, who); }

  @GetMapping("/plants/{plantId}/attendance") @PreAuthorize("@perm.can('LABOUR','VIEW')")
  public List<Map<String, Object>> attendance(@PathVariable UUID plantId, @RequestParam LocalDate date) { return l.attendance(plantId, date); }

  @PostMapping("/attendance") @PreAuthorize("@perm.can('LABOUR','CREATE')")
  public Map<String, Object> mark(@RequestBody AttendanceRequest b, Authentication who) { return l.markAttendance(b, who); }

  @GetMapping("/plants/{plantId}/piece-work") @PreAuthorize("@perm.can('LABOUR','VIEW')")
  public List<Map<String, Object>> pieceWork(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) { return l.pieceWork(plantId, from, to); }

  @PostMapping("/piece-work") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('LABOUR','CREATE')")
  public Map<String, Object> piece(@RequestBody PieceRequest b, Authentication who) { return l.recordPieceWork(b, who); }

  @PostMapping("/advances") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('LABOUR','CREATE')")
  public Map<String, Object> advance(@RequestBody AdvanceRequest b, Authentication who) { return l.giveAdvance(b, who); }

  @GetMapping("/plants/{plantId}/wage-sheets") @PreAuthorize("@perm.can('LABOUR','VIEW')")
  public List<Map<String, Object>> sheets(@PathVariable UUID plantId) { return l.sheets(plantId); }

  @GetMapping("/wage-sheets/{id}") @PreAuthorize("@perm.can('LABOUR','VIEW')")
  public Map<String, Object> sheet(@PathVariable UUID id) { return l.sheet(id); }

  @PostMapping("/wage-sheets") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('LABOUR','CREATE')")
  public Map<String, Object> prepare(@RequestBody SheetRequest b, Authentication who) { return l.prepare(b, who); }

  @PostMapping("/wage-sheets/{id}/approve") @PreAuthorize("@perm.can('LABOUR','APPROVE')")
  public Map<String, Object> approve(@PathVariable UUID id, @RequestBody(required = false) NoteBody b, Authentication who) { return l.approve(id, b == null ? null : b.note(), who); }

  @PostMapping("/wage-sheets/{id}/pay") @PreAuthorize("@perm.can('LABOUR','CREATE')")
  public Map<String, Object> pay(@PathVariable UUID id, @RequestBody PayRequest b, Authentication who) { return l.pay(id, b, who); }
}
