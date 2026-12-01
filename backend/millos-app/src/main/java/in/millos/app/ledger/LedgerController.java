package in.millos.app.ledger;

import in.millos.app.ledger.LedgerService.AccountRequest;
import in.millos.app.ledger.LedgerService.JournalRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Final accounts: read by accounts viewers (owner, accountant, CA); journals posted by those who approve in accounts. */
@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {
  private final LedgerService l;
  public LedgerController(LedgerService l) { this.l = l; }

  @GetMapping("/plants/{plantId}/trial-balance") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> tb(@PathVariable UUID plantId, @RequestParam LocalDate asOf) { return l.trialBalance(plantId, asOf); }
  @GetMapping("/plants/{plantId}/profit-and-loss") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> pl(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) { return l.profitAndLoss(plantId, from, to); }
  @GetMapping("/plants/{plantId}/balance-sheet") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> bs(@PathVariable UUID plantId, @RequestParam LocalDate asOf) { return l.balanceSheet(plantId, asOf); }
  @GetMapping("/plants/{plantId}/journals") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> journals(@PathVariable UUID plantId) { return l.journals(plantId); }
  @PostMapping("/journals") @PreAuthorize("@perm.can('ACCOUNTS','APPROVE')")
  public Map<String, Object> post(@RequestBody JournalRequest r, Authentication who) { return l.postJournal(r, who); }
  @GetMapping("/accounts") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> chart() { return l.chart(); }
  @PostMapping("/accounts") @PreAuthorize("@perm.can('ACCOUNTS','APPROVE')")
  public Map<String, Object> add(@RequestBody AccountRequest r, Authentication who) { return l.addAccount(r, who); }
}
