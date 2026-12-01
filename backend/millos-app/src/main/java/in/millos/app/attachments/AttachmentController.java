package in.millos.app.attachments;

import in.millos.app.attachments.AttachmentService.AttachRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Attachment records (files stay on the device). Anyone signed in to the mill may attach to and read its records. */
@RestController
@RequestMapping("/api/v1/attachments")
public class AttachmentController {
  private final AttachmentService s;
  public AttachmentController(AttachmentService s) { this.s = s; }

  @GetMapping public List<Map<String, Object>> list(@RequestParam String recordType, @RequestParam String recordId) { return s.list(recordType, recordId); }
  @GetMapping("/expiring") public List<Map<String, Object>> expiring(@RequestParam(defaultValue = "30") int days) { return s.expiring(Math.max(0, Math.min(365, days))); }
  @PostMapping public Map<String, Object> attach(@RequestBody AttachRequest r, Authentication who) { return s.attach(r, who); }
  public record RemoveRequest(String reason) {}
  @PostMapping("/{id}/remove") public void remove(@PathVariable UUID id, @RequestBody RemoveRequest r, Authentication who) { s.remove(id, r.reason(), who); }
}
