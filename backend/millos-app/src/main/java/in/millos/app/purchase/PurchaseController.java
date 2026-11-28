package in.millos.app.purchase;

import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/purchase")
public class PurchaseController {
  private final JdbcClient jdbc;
  public PurchaseController(JdbcClient jdbc) { this.jdbc = jdbc; }

  @GetMapping("/bills") @PreAuthorize("@perm.can('PURCHASE','VIEW')") @Transactional(readOnly = true)
  public List<Map<String, Object>> bills(@RequestParam(defaultValue = "50") int limit) {
    return jdbc.sql("""
        select b.id, b.bill_no as "billNo", t.token_no as "tokenNo", t.party_name as party, t.purchase_type as "purchaseType", b.payable_qtl as "payableQtl",
               b.rate_per_qtl as "ratePerQtl", b.paddy_value as "paddyValue", b.advance_adjusted as "advanceAdjusted", b.broker_commission as "brokerCommission",
               b.net_payable as "netPayable", b.status, b.created_at as "createdAt"
        from purchase_bill b join gate_token t on t.id = b.token_id order by b.created_at desc limit ?""").param(Math.min(Math.max(limit, 1), 500)).query().listOfRows();
  }
}
