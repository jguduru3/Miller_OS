package in.millos.app.web;

import static in.millos.app.Harness.*;

import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Database refusals reach the desk as the business rule's own words (422), never as a bare "database refused". */
public final class ErrorMappingScenario {
  public static void run() {
    System.out.println("\n## API error wording (real ApiExceptionHandler)");
    ApiExceptionHandler h = new ApiExceptionHandler();
    Map<String, String> cases = Map.of(
        "ERROR: not enough stock: 3.000 MT of PADDY at Silo 1, 5.000 requested", "Not enough stock: 3.000 MT of PADDY at Silo 1, 5.000 requested",
        "ERROR: location over capacity: Godown K holds 20 of 25 MT, 6 more requested", "Location over capacity: Godown K holds 20 of 25 MT, 6 more requested",
        "ERROR: lot not released by QC", "This lot is not released by QC and cannot be dispatched",
        "ERROR: new row violates check constraint \"sales_order_line_not_over\"", "That is more than remains on the order",
        "ERROR: weighbridge signature does not match", "The weighbridge reading was altered or is not from a registered weighbridge; capture it again from the indicator");
    cases.forEach((cause, expected) -> {
      ProblemDetail p = h.integrity(new DataIntegrityViolationException("x", new RuntimeException(cause)));
      ok("'" + cause.substring(7, Math.min(cause.length(), 45)) + "…' -> 422 with the rule's wording", p.getStatus() == HttpStatus.UNPROCESSABLE_ENTITY && expected.equals(p.getDetail()));
    });
    ProblemDetail other = h.integrity(new DataIntegrityViolationException("x", new RuntimeException("ERROR: duplicate key value violates unique constraint \"x\"")));
    ok("an unknown database refusal stays a 409 without leaking SQL", other.getStatus() == HttpStatus.CONFLICT && !other.getDetail().contains("duplicate"));
  }
}
