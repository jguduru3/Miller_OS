package in.millos.app.web;

import in.millos.app.gate.GateRepository;
import in.millos.app.production.ProductionService;
import in.millos.app.qc.QcService;
import in.millos.domain.qc.QcRuleViolation;
import in.millos.app.stock.InventoryService;
import in.millos.domain.stock.StockRuleViolation;
import in.millos.app.sales.SalesService;
import in.millos.domain.sales.SalesRuleViolation;
import in.millos.app.accounts.AccountsService;
import in.millos.domain.accounts.AccountsRuleViolation;
import in.millos.app.admin.AdminService;
import in.millos.domain.admin.AdminRuleViolation;
import in.millos.domain.reports.ReportRuleViolation;
import in.millos.app.cmr.CmrService;
import in.millos.domain.cmr.CmrRuleViolation;
import in.millos.domain.maintenance.MaintenanceRuleViolation;
import in.millos.domain.energy.EnergyRuleViolation;
import in.millos.domain.labour.LabourRuleViolation;
import in.millos.domain.gst.GstReturnRuleViolation;
import in.millos.app.importer.ImportService;
import in.millos.app.labour.LabourService;
import in.millos.app.energy.EnergyService;
import in.millos.app.maintenance.MaintenanceService;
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
  @ExceptionHandler({GateRuleViolation.class, PurchaseRuleViolation.class, ProductionRuleViolation.class, QcRuleViolation.class, StockRuleViolation.class, SalesRuleViolation.class, AccountsRuleViolation.class, AdminRuleViolation.class, ReportRuleViolation.class, CmrRuleViolation.class, MaintenanceRuleViolation.class, EnergyRuleViolation.class, LabourRuleViolation.class, GstReturnRuleViolation.class, ImportService.ImportRefused.class, in.millos.domain.production.Planning.PlanRuleViolation.class, in.millos.app.attachments.AttachmentService.AttachmentRuleViolation.class, in.millos.domain.messaging.Messaging.MessagingRuleViolation.class, in.millos.app.ledger.LedgerService.LedgerRuleViolation.class})
  ProblemDetail rule(RuntimeException e) { return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", e.getMessage()); }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ProblemDetail conflict(RuntimeException e) { return problem(HttpStatus.CONFLICT, "Changed by someone else", e.getMessage()); }

  @ExceptionHandler({GateRepository.TokenNotFound.class, ProductionService.LotNotFound.class, QcService.QcNotFound.class, InventoryService.StockNotFound.class, SalesService.SalesNotFound.class, AccountsService.AccountsNotFound.class, AdminService.AdminNotFound.class, CmrService.CmrNotFound.class, MaintenanceService.MaintenanceNotFound.class, EnergyService.EnergyNotFound.class, LabourService.LabourNotFound.class})
  ProblemDetail notFound(RuntimeException e) { return problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage()); }

  /** Rules the database enforces itself (triggers), translated to the wording a desk can show. */
  static final java.util.Map<String, String> DB_RULES = java.util.Map.ofEntries(
      java.util.Map.entry("weighbridge signature does not match", "The weighbridge reading was altered or is not from a registered weighbridge; capture it again from the indicator"),
      java.util.Map.entry("weighbridge reading is too old", "Weighbridge reading is too old; capture it again from the indicator"),
      java.util.Map.entry("live weight without a weighbridge signature", "Capture the weight from the weighbridge indicator (signed reading), or enter it manually with a reason"),
      java.util.Map.entry("manual weight on this token is not approved", "A manual weight on this token is waiting for approval by the owner or mill manager"),
      java.util.Map.entry("lot is closed", "This lot is closed; reopen it to make a correction"),
      java.util.Map.entry("lot outputs exceed input", "Outputs of this lot would exceed what was issued in"),
      java.util.Map.entry("nothing recorded to reverse", "There is nothing recorded to reverse for this entry"),
      java.util.Map.entry("source lot is on QC hold", "The source lot failed QC and is on hold; it moves on after a passing re-test or a concession"),
      java.util.Map.entry("lot not released by QC", "This lot is not released by QC and cannot be dispatched"),
      java.util.Map.entry("rice dispatched without a lot", "Rice is dispatched from a lot; choose the lot"),
      java.util.Map.entry("invoice settled beyond its total", "That is more than is still due on the invoice"),
      java.util.Map.entry("receipt allocated beyond its amount", "That is more than is left on the receipt"),
      java.util.Map.entry("bill paid beyond what is owed", "That is more than is still due on the bill"),
      java.util.Map.entry("a payment is decided once and never edited", "This payment has already been decided"),
      java.util.Map.entry("the person who entered a receipt cannot cancel it", "The person who entered a receipt cannot cancel it"),
      java.util.Map.entry("the mill must keep at least one active owner", "The mill must keep at least one active owner"),
      java.util.Map.entry("the depot result is recorded once and the note never edited", "The depot result for this note is already recorded"));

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
    if (cause.contains("sales_order_line_not_over")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "That is more than remains on the order");
    if (cause.contains("dispatch_eway_required")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "An e-way bill is required above ₹50,000");
    if (cause.contains("no note can be dated in that month")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "GSTR-1 for this month is filed; no note can be dated in it");
    if (cause.contains("no invoice can be dated in that month")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "GSTR-1 for this month is filed; no invoice can be dated in it");
    if (cause.contains("breakdown_one_open_per_machine")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "This machine already has an open breakdown");
    if (cause.contains("gate_token_cmr_agreement")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "A CMR truck needs its CMR agreement, and only a CMR truck carries one");
    if (cause.contains("app_user_email_once")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "That email is already a user of this mill");
    if (cause.contains("receipt_cash_269st")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "Cash of ₹2,00,000 or more from one person in a day is not allowed (Income Tax Sec 269ST)");
    if (cause.contains("payment_cash_40a3")) return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule", "Cash above ₹10,000 a day to one payee is not allowed as an expense (Income Tax Sec 40A(3))");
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
