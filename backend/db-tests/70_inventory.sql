-- Inventory: locations backfilled, capacity enforced, transfers balance, decided counts are final, maker-checker.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

INSERT INTO stock_location(tenant_id, plant_id, code, kind, capacity_mt) VALUES
  (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','SILO',100),
  (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Godown A','GODOWN',NULL);
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','RECEIPT',90,'r1');

-- Capacity: 90 of 100 MT; 10.001 more is refused, 10 fits.
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1509','RECEIPT',10.001,'r2');
  RAISE EXCEPTION 'ASSERTION FAILED: silo overfilled';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1509','RECEIPT',10,'r3');

-- A balanced transfer commits; a one-sided one is refused at commit.
BEGIN;
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, transfer_ref) VALUES
  (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','TRANSFER_OUT',-30,'TR-1','TR-1'),
  (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Godown A','PADDY-1121','TRANSFER_IN',30,'TR-1','TR-1');
COMMIT;
SELECT pg_temp.check((SELECT qty_mt FROM stock_balance WHERE location = 'Godown A') = 30, 'transfer arrived');
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, transfer_ref)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','TRANSFER_OUT',-5,'TR-2','TR-2');
  SET CONSTRAINTS stock_transfer_balances IMMEDIATE;
  RAISE EXCEPTION 'ASSERTION FAILED: one-sided transfer accepted';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
SELECT pg_temp.check((SELECT count(*) FROM stock_ledger WHERE transfer_ref = 'TR-2') = 0, 'one-sided transfer rolled back');
-- Two sides that do not match (5 MT out, 4 MT in) would lose a tonne: refused.
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, transfer_ref) VALUES
    (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','TRANSFER_OUT',-5,'TR-3','TR-3'),
    (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Godown A','PADDY-1121','TRANSFER_IN',4,'TR-3','TR-3');
  SET CONSTRAINTS stock_transfer_balances IMMEDIATE;
  RAISE EXCEPTION 'ASSERTION FAILED: unbalanced transfer accepted';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- A "transfer" from a place to itself is refused.
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, transfer_ref) VALUES
    (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','TRANSFER_OUT',-5,'TR-4','TR-4'),
    (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','TRANSFER_IN',5,'TR-4','TR-4');
  SET CONSTRAINTS stock_transfer_balances IMMEDIATE;
  RAISE EXCEPTION 'ASSERTION FAILED: transfer to the same place accepted';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- Counts: the counter cannot decide, a rejection needs a reason, a decided count is final.
INSERT INTO stock_count(id, tenant_id, plant_id, location, item, book_mt, physical_mt, variance_mt, variance_pct, rate_per_qtl, variance_value, status, counted_by)
  VALUES ('c0000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Godown A','PADDY-1121',30,28,-2,-6.67,2300,-46000,'PENDING','store');
DO $$ BEGIN
  UPDATE stock_count SET status = 'POSTED', decided_by = 'store' WHERE id = 'c0000000-0000-0000-0000-000000000001';
  RAISE EXCEPTION 'ASSERTION FAILED: counter approved own count';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE stock_count SET status = 'REJECTED', decided_by = 'owner' WHERE id = 'c0000000-0000-0000-0000-000000000001';
  RAISE EXCEPTION 'ASSERTION FAILED: rejection without reason';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE stock_count SET status = 'POSTED', decided_by = 'owner', decided_at = now(), posted_mt = -2 WHERE id = 'c0000000-0000-0000-0000-000000000001';
DO $$ BEGIN
  UPDATE stock_count SET status = 'REJECTED', decision_reason = 'changed mind' WHERE id = 'c0000000-0000-0000-0000-000000000001';
  RAISE EXCEPTION 'ASSERTION FAILED: decided count changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Another mill sees no locations, counts or minimum levels.
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM stock_location) + (SELECT count(*) FROM stock_count) + (SELECT count(*) FROM stock_reorder) = 0, 'mill B sees nothing');

RESET ROLE;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
  WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0, 'every tenant table forces RLS');
