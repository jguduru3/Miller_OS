package in.millos.app.web;

import in.millos.app.gate.GateRepository;
import in.millos.app.production.ProductionService;
import in.millos.app.qc.QcService;
import in.millos.domain.qc.QcRuleViolation;
import in.millos.app.stock.InventoryService;
import in.millos.domain.stock.StockRuleViolation;
import in.millos.domain.gate.GateRuleViolation;
import in.millos.domain.production.ProductionRuleViolation;
import in.millos.domain.purchase.PurchaseRuleViolation;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** RFC 9457 problem responses. Business-rule refusals are 422 with the rule's own wording so desks can show it as-is. */
@RestControllerAdvice
public class ApiExceptionHandler {
  @ExceptionHandler({GateRuleViolation.class, PurchaseRuleViolation.class, ProductionRuleViolation.class, QcRuleViolation.class, StockRuleViolation.class})
  ProblemDetail rule(RuntimeException e) { return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", e.getMessage()); }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ProblemDetail conflict(RuntimeException e) { return problem(HttpStatus.CONFLICT, "Changed by someone else", e.getMessage()); }

  @ExceptionHandler({GateRepository.TokenNotFound.class, ProductionService.LotNotFound.class, QcService.QcNotFound.class, InventoryService.StockNotFound.class})
  ProblemDetail notFound(RuntimeException e) { return problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage()); }

  /** Rules the database enforces itself (triggers), translated to the wording a desk can show. */
  static final java.util.Map<String, String> DB_RULES = java.util.Map.of(
      "weighbridge signature does not match", "The weighbridge reading was altered or is not from a registered weighbridge; capture it again from the indicator",
      "weighbridge reading is too old", "Weighbridge reading is too old; capture it again from the indicator",
      "live weight without a weighbridge signature", "Capture the weight from the weighbridge indicator (signed reading), or enter it manually with a reason",
      "manual weight on this token is not approved", "A manual weight on this token is waiting for approval by the owner or mill manager",
      "lot is closed", "This lot is closed; reopen it to make a correction",
      "lot outputs exceed input", "Outputs of this lot would exceed what was issued in",
      "nothing recorded to reverse", "There is nothing recorded to reverse for this entry",
      "source lot is on QC hold", "The source lot failed QC and is on hold; it moves on after a passing re-test or a concession");

  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail integrity(DataIntegrityViolationException e) {
    String cause = String.valueOf(e.getMostSpecificCause().getMessage());
    for (var r : DB_RULES.entrySet()) if (cause.contains(r.getKey())) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", r.getValue());
    if (cause.contains("not enough stock")) {
      String line = cause.substring(cause.indexOf("not enough stock")).split("\\R")[0];
      return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "Not enough stock" + line.substring("not enough stock".length()));
    }
    if (cause.contains("location over capacity")) {
      String line = cause.substring(cause.indexOf("location over capacity")).split("\\R")[0];
      return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "Location over capacity" + line.substring("location over capacity".length()));
    }
    if (cause.contains("a decided count is final")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "This count has already been decided");
    if (cause.contains("lot_movement_reversed_once")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "This entry was already reversed");
    if (cause.contains("weighment_nonce_once")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "This weighbridge reading was already used; capture a new one");
    return problem(HttpStatus.CONFLICT, "Data integrity", "The database refused this change");
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail bad(IllegalArgumentException e) { return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage()); }

  private static ProblemDetail problem(HttpStatus s, String title, String detail) {
    ProblemDetail p = ProblemDetail.forStatusAndDetail(s, detail);
    p.setTitle(title);
    return p;
  }
}
