package in.millos.app.sales;

import in.millos.app.sales.SalesService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Customers, sales orders with credit control, dispatch as tax invoices with e-way bill and QC release. */
@RestController
@RequestMapping("/api/v1/sales")
public class SalesController {
  private final SalesService sales;
  public SalesController(SalesService sales) { this.sales = sales; }

  public record OrderBody(@NotNull UUID plantId, @NotNull UUID customerId, @NotEmpty List<LineRequest> lines, boolean quotation) {}
  public record ReasonBody(String reason) {}
  public record DispatchBody(@NotNull UUID orderId, @NotBlank String vehicleNo, String transporter, Integer distanceKm, String ewayBillNo, @NotEmpty List<DispatchLineRequest> lines) {}

  @GetMapping("/customers") @PreAuthorize("@perm.can('SALES','VIEW')")
  public List<Map<String, Object>> customers() { return sales.customers(); }

  @PostMapping("/customers") @PreAuthorize("@perm.can('SALES','CREATE')")
  public Map<String, Object> saveCustomer(@RequestBody CustomerRequest b, Authentication who) { return sales.saveCustomer(b, who); }

  @PostMapping("/orders") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('SALES','CREATE')")
  public OrderView createOrder(@Valid @RequestBody OrderBody b, Authentication who) { return sales.createOrder(new OrderRequest(b.plantId(), b.customerId(), b.lines(), b.quotation()), who); }

  @PostMapping("/orders/{id}/confirm") @PreAuthorize("@perm.can('SALES','CREATE')")
  public OrderView confirm(@PathVariable UUID id, @RequestBody(required = false) ReasonBody b, Authentication who) {
    return sales.confirm(id, new ConfirmRequest(b == null ? null : b.reason()), who);
  }

  @PostMapping("/orders/{id}/cancel") @PreAuthorize("@perm.can('SALES','CANCEL')")
  public OrderView cancel(@PathVariable UUID id, @RequestBody ReasonBody b, Authentication who) { return sales.cancel(id, b == null ? null : b.reason(), who); }

  @GetMapping("/plants/{plantId}/orders") @PreAuthorize("@perm.can('SALES','VIEW')")
  public List<Map<String, Object>> orders(@PathVariable UUID plantId, @RequestParam(required = false) String status) { return sales.orders(plantId, status); }

  @GetMapping("/orders/{id}") @PreAuthorize("@perm.can('SALES','VIEW')")
  public Map<String, Object> order(@PathVariable UUID id) { return sales.order(id); }

  @PostMapping("/dispatches") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("@perm.can('SALES','CREATE') or @perm.can('INVENTORY','CREATE')")
  public DispatchView dispatch(@Valid @RequestBody DispatchBody b, Authentication who) {
    return sales.dispatch(new DispatchRequest(b.orderId(), b.vehicleNo(), b.transporter(), b.distanceKm(), b.ewayBillNo(), b.lines()), who);
  }

  @GetMapping("/plants/{plantId}/dispatches") @PreAuthorize("@perm.can('SALES','VIEW') or @perm.can('ACCOUNTS','VIEW')")
  public List<Map<String, Object>> dispatches(@PathVariable UUID plantId) { return sales.dispatches(plantId); }

  @GetMapping("/dispatches/{id}/invoice") @PreAuthorize("@perm.can('SALES','VIEW') or @perm.can('ACCOUNTS','VIEW')")
  public Map<String, Object> invoice(@PathVariable UUID id) { return sales.invoice(id); }
}
