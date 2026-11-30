-- The demo seed (V1000) weighs tokens 1105-1107 in and out but never booked their paddy into stock, so seed stock did
-- not reconcile to seed weighments. Book the receipts exactly as GateService does on tare (net = gross - tare).
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, reference, occurred_at)
SELECT g.tenant_id, g.plant_id, g.godown, 'PADDY-' || coalesce(g.variety, 'UNSPECIFIED'), 'RECEIPT',
       (sum(w.kg) FILTER (WHERE w.kind = 'GROSS') - sum(w.kg) FILTER (WHERE w.kind = 'TARE')) / 1000.0, g.bags, 'Token ' || g.token_no,
       max(w.captured_at)
FROM gate_token g JOIN weighment w ON w.token_id = g.id
WHERE g.tenant_id = 'd0000000-0000-4000-8000-000000000001' AND g.token_no IN (1105, 1106, 1107)
  AND NOT EXISTS (SELECT 1 FROM stock_ledger s WHERE s.tenant_id = g.tenant_id AND s.reference = 'Token ' || g.token_no AND s.movement = 'RECEIPT')
GROUP BY g.tenant_id, g.plant_id, g.godown, g.variety, g.bags, g.token_no
HAVING count(*) FILTER (WHERE w.kind = 'TARE') = 1;
