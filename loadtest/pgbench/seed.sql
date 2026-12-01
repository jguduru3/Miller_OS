-- 200 mills, one plant each, ~400k historic stock movements and 100k tokens so indexes are realistic.
INSERT INTO tenant(id, code, name, status)
  SELECT ('00000000-0000-0000-0000-' || lpad(g::text, 12, '0'))::uuid, 'MILL' || g, 'Mill ' || g, 'ACTIVE' FROM generate_series(1,200) g;
-- The bench writes weighments straight to the database (no edge gateway), so these mills opt out of signed readings.
INSERT INTO tenant_setting(tenant_id, key, value, updated_by)
  SELECT ('00000000-0000-0000-0000-' || lpad(g::text, 12, '0'))::uuid, 'weighbridge', '{"requireSignedReadings": false}', 'bench' FROM generate_series(1,200) g;
INSERT INTO plant(id, tenant_id, code, name)
  SELECT ('aaaaaaaa-0000-0000-0000-' || lpad(g::text, 12, '0'))::uuid, ('00000000-0000-0000-0000-' || lpad(g::text, 12, '0'))::uuid, 'U1', 'Unit 1' FROM generate_series(1,200) g;
ALTER TABLE stock_ledger DISABLE TRIGGER stock_ledger_outbox;
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, occurred_at)
  SELECT ('00000000-0000-0000-0000-' || lpad((1 + g % 200)::text, 12, '0'))::uuid, ('aaaaaaaa-0000-0000-0000-' || lpad((1 + g % 200)::text, 12, '0'))::uuid,
         'Silo ' || (1 + g % 3), 'PADDY-' || (ARRAY['1121','1509','1718','BPT5204'])[1 + g % 4], 'RECEIPT', 20 + (g % 15), 'seed', now() - (g % 365) * interval '1 day'
  FROM generate_series(1, 400000) g;
ALTER TABLE stock_ledger ENABLE TRIGGER stock_ledger_outbox;
INSERT INTO gate_token(tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage, opened_at)
  SELECT ('00000000-0000-0000-0000-' || lpad((1 + g % 200)::text, 12, '0'))::uuid, ('aaaaaaaa-0000-0000-0000-' || lpad((1 + g % 200)::text, 12, '0'))::uuid,
         g, 'TS 05 UB ' || g, 'Farmer ' || g, 'DIRECT', 'EXITED', now() - (g % 365) * interval '1 day' FROM generate_series(1, 100000) g;
CREATE SEQUENCE bench_token_seq START 1000000; GRANT USAGE ON SEQUENCE bench_token_seq TO millos_app;
ANALYZE;
