package in.millos.app.accounts;

import in.millos.app.accounts.AccountsService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Receipts, payments with approval, receivables and payables with ageing, day book, Tally export. */
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountsController {

  /** The monthly stock statement for the bank, with the drawing power on the cash-credit limit. */
  @GetMapping("/plants/{plantId}/bank-statement") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> bankStatement(@PathVariable UUID plantId, @RequestParam java.time.LocalDate asOf) { return bank.statement(plantId, asOf); }

  private final AccountsService accounts;
  private final BankStatementService bank;
  public AccountsController(AccountsService accounts, BankStatementService bank) { this.accounts = accounts; this.bank = bank; }

  public record ReceiptBody(@NotNull UUID plantId, @NotNull UUID customerId, @NotNull BigDecimal amount, @NotBlank String mode, String reference, LocalDate receivedOn) {}
  public record PaymentBody(@NotNull UUID plantId, @NotEmpty List<UUID> billIds, @NotNull BigDecimal amount, @NotBlank String mode, String reference) {}
  public record ReasonBody(String reason) {}
  public record DecisionBody(@NotNull Boolean approve, String reason) {}

  @PostMapping("/receipts") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('ACCOUNTS','CREATE')")
  public ReceiptView receipt(@Valid @RequestBody ReceiptBody b, Authentication who) {
    return accounts.recordReceipt(new ReceiptRequest(b.plantId(), b.customerId(), b.amount(), b.mode(), b.reference(), b.receivedOn()), who);
  }

  @PostMapping("/receipts/{id}/cancel") @PreAuthorize("@perm.can('ACCOUNTS','APPROVE')")
  public Map<String, Object> cancelReceipt(@PathVariable UUID id, @RequestBody ReasonBody b, Authentication who) { return accounts.cancelReceipt(id, b == null ? null : b.reason(), who); }

  @GetMapping("/plants/{plantId}/receipts") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> receipts(@PathVariable UUID plantId) { return accounts.receipts(plantId); }

  @GetMapping("/plants/{plantId}/receivables") @PreAuthorize("@perm.can('ACCOUNTS','VIEW') or @perm.can('SALES','VIEW')")
  public Map<String, Object> receivables(@PathVariable UUID plantId) { return accounts.receivables(plantId); }

  @PostMapping("/payments") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('ACCOUNTS','CREATE')")
  public PaymentView pay(@Valid @RequestBody PaymentBody b, Authentication who) { return accounts.requestPayment(new PaymentRequest(b.plantId(), b.billIds(), b.amount(), b.mode(), b.reference()), who); }

  @PostMapping("/payments/{id}/decision") @PreAuthorize("@perm.can('ACCOUNTS','APPROVE')")
  public PaymentView decide(@PathVariable UUID id, @Valid @RequestBody DecisionBody b, Authentication who) { return accounts.decidePayment(id, new Decision(b.approve(), b.reason()), who); }

  @GetMapping("/plants/{plantId}/payments") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> payments(@PathVariable UUID plantId) { return accounts.payments(plantId); }

  @GetMapping("/plants/{plantId}/payables") @PreAuthorize("@perm.can('ACCOUNTS','VIEW') or @perm.can('PURCHASE','VIEW')")
  public Map<String, Object> payables(@PathVariable UUID plantId) { return accounts.payables(plantId); }

  @GetMapping("/plants/{plantId}/day-book") @PreAuthorize("@perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> dayBook(@PathVariable UUID plantId, @RequestParam LocalDate date) { return accounts.dayBook(plantId, date); }

  /** Tally XML import file for the period. */
  @GetMapping(value = "/plants/{plantId}/tally", produces = "application/xml") @PreAuthorize("@perm.can('ACCOUNTS','EXPORT')")
  public org.springframework.http.ResponseEntity<String> tally(@PathVariable UUID plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
    return org.springframework.http.ResponseEntity.ok()
        .header("Content-Disposition", "attachment; filename=\"millos-tally-" + from + "-to-" + to + ".xml\"")
        .body(accounts.tallyExport(plantId, from, to));
  }
}
