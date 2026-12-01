-- Production lots: append-only journal, totals from the journal, outputs <= input, closed lots frozen,
-- stock never negative (serialised), tenant isolation of lots.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1'),
                                                    ('bbbbbbbb-0000-0000-0000-000000000001','22222222-2222-2222-2222-222222222222','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

-- 100 MT paddy received into Silo 1.
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','RECEIPT',100,'Token 1');
INSERT INTO production_lot(id, tenant_id, plant_id, lot_no, kind, variety, status, opened_by)
  VALUES ('f0000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','MILL-U1-0001','MILLING','1121','OPEN','pragun');

-- Issuing more paddy than the silo holds is refused by the database.
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, lot_ref, reference)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','CONSUMPTION',-100.001,'MILL-U1-0001','x');
  RAISE EXCEPTION 'ASSERTION FAILED: stock went negative';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Issue 40 MT: stock consumption + lot input; lot totals follow the journal.
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, lot_ref, reference)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','CONSUMPTION',-40,'MILL-U1-0001','Issue to MILL-U1-0001');
INSERT INTO lot_movement(tenant_id, lot_id, kind, kg, location, item, actor)
  VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','INPUT',40000,'Silo 1','PADDY-1121','pragun');
SELECT pg_temp.check((SELECT qty_mt FROM stock_balance WHERE location = 'Silo 1' AND item = 'PADDY-1121') = 60, 'silo has 60 MT left');
SELECT pg_temp.check((SELECT kg FROM lot_output WHERE fraction = 'INPUT') = 40000, 'lot input total 40,000 kg');

-- Outputs: 52% head, 21% husk. Totals accumulate per fraction.
INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, location, item, actor)
  VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','OUTPUT','HEAD_RICE',20000,'Godown A','RICE-HEAD-1121','pragun'),
         (current_tenant(),'f0000000-0000-0000-0000-000000000001','OUTPUT','HEAD_RICE',800,'Godown A','RICE-HEAD-1121','pragun'),
         (current_tenant(),'f0000000-0000-0000-0000-000000000001','OUTPUT','HUSK',8400,'Yard','HUSK','pragun');
SELECT pg_temp.check((SELECT kg FROM lot_output WHERE fraction = 'HEAD_RICE') = 20800, 'head rice accumulates');

-- Outputs can never exceed input, even written directly.
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','OUTPUT','BRAN',10801,'pragun');
  RAISE EXCEPTION 'ASSERTION FAILED: outputs exceeded input';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- A reversal needs a reason, subtracts, and cannot take a fraction below zero.
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','REVERSAL','HEAD_RICE',800,'manager');
  RAISE EXCEPTION 'ASSERTION FAILED: reversal without reason';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor, reason, reverses_id)
  SELECT current_tenant(),'f0000000-0000-0000-0000-000000000001','REVERSAL','HEAD_RICE',800,'manager','Double entry', id FROM lot_movement WHERE kind = 'OUTPUT' AND kg = 800;
SELECT pg_temp.check((SELECT kg FROM lot_output WHERE fraction = 'HEAD_RICE') = 20000, 'reversal subtracted');
-- The same entry cannot be reversed twice.
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor, reason, reverses_id)
    SELECT current_tenant(),'f0000000-0000-0000-0000-000000000001','REVERSAL','HEAD_RICE',800,'manager','again', id FROM lot_movement WHERE kind = 'OUTPUT' AND kg = 800;
  RAISE EXCEPTION 'ASSERTION FAILED: entry reversed twice';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor, reason)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','REVERSAL','BRAN',1,'manager','none recorded');
  RAISE EXCEPTION 'ASSERTION FAILED: fraction went below zero';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- The journal is append-only.
DO $$ BEGIN
  UPDATE lot_movement SET kg = 1;
  RAISE EXCEPTION 'ASSERTION FAILED: movement edited';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- A closed lot takes no movements.
UPDATE production_lot SET status = 'CLOSED', closed_at = now(), closed_by = 'pragun' WHERE id = 'f0000000-0000-0000-0000-000000000001';
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','OUTPUT','BRAN',1,'pragun');
  RAISE EXCEPTION 'ASSERTION FAILED: movement on closed lot';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Another mill sees none of it and cannot write to this lot.
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM lot_movement) = 0 AND (SELECT count(*) FROM production_lot) = 0, 'mill B sees no lots');
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, fraction, kg, actor)
    VALUES ('11111111-1111-1111-1111-111111111111','f0000000-0000-0000-0000-000000000001','OUTPUT','BRAN',1,'intruder');
  RAISE EXCEPTION 'ASSERTION FAILED: cross-mill movement written';
EXCEPTION WHEN insufficient_privilege OR check_violation OR foreign_key_violation THEN NULL; END $$;

RESET ROLE;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
  WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0, 'every tenant table forces RLS');
