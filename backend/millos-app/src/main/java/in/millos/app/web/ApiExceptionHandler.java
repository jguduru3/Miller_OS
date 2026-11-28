package in.millos.app.web;

import in.millos.app.gate.GateRepository;
import in.millos.domain.gate.GateRuleViolation;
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
  @ExceptionHandler({GateRuleViolation.class, PurchaseRuleViolation.class})
  ProblemDetail rule(RuntimeException e) { return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", e.getMessage()); }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ProblemDetail conflict(RuntimeException e) { return problem(HttpStatus.CONFLICT, "Changed by someone else", e.getMessage()); }

  @ExceptionHandler(GateRepository.TokenNotFound.class)
  ProblemDetail notFound(RuntimeException e) { return problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage()); }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail integrity(DataIntegrityViolationException e) { return problem(HttpStatus.CONFLICT, "Data integrity", "The database refused this change"); }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail bad(IllegalArgumentException e) { return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage()); }

  private static ProblemDetail problem(HttpStatus s, String title, String detail) {
    ProblemDetail p = ProblemDetail.forStatusAndDetail(s, detail);
    p.setTitle(title);
    return p;
  }
}
