package in.millos.domain.stock;

import java.math.BigDecimal;

/** Moving stock between two locations of one plant: a pair of ledger rows (out and in) under one reference. */
public record Transfer(String fromLocation, String toLocation, String item, BigDecimal qtyMt) {
  public Transfer {
    if (blank(fromLocation) || blank(toLocation)) throw new StockRuleViolation("Choose where the stock moves from and to");
    if (fromLocation.trim().equalsIgnoreCase(toLocation.trim())) throw new StockRuleViolation("Choose a different location to move the stock to");
    if (blank(item)) throw new StockRuleViolation("Choose the item to move");
    if (qtyMt == null || qtyMt.signum() <= 0) throw new StockRuleViolation("Quantity to move must be positive");
    if (qtyMt.scale() > 3) throw new StockRuleViolation("Quantity is recorded to the kilogram (3 decimals of a tonne)");
  }
  private static boolean blank(String s) { return s == null || s.isBlank(); }
}
