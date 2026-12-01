-- Item catalogue and production plans (V28).
\set ON_ERROR_STOP 1
BEGIN;
INSERT INTO tenant(id, code, name, status) VALUES ('e0000000-0000-4000-8000-000000000001', 'PLANT', 'Plan test mill', 'ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('e0000000-0000-4000-8000-0000000000a1', 'e0000000-0000-4000-8000-000000000001', 'U1', 'Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id', 'e0000000-0000-4000-8000-000000000001', true);
DO $$ BEGIN
  IF plan_shift_end('2026-12-01', 'C') <> timestamptz '2026-12-02 06:00+05:30' THEN RAISE EXCEPTION 'FAIL: night shift end'; END IF;
  IF plan_shift_end('2026-12-01', 'A') <> timestamptz '2026-12-01 14:00+05:30' THEN RAISE EXCEPTION 'FAIL: shift A end'; END IF;
END $$;
INSERT INTO item_master(tenant_id, code, name, kind, hsn, created_by) VALUES (current_tenant(), 'RICE-1121-DUBAR', '1121 Raw Dubar', 'BROKEN', '100640', 'x');
DO $$ BEGIN
  INSERT INTO item_master(tenant_id, code, name, kind, created_by) VALUES (current_tenant(), 'rice dubar', 'x y', 'BROKEN', 'x');
  RAISE EXCEPTION 'FAIL: a lower-case code with a space accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
-- A future shift can be planned, changed and removed.
INSERT INTO production_plan(id, tenant_id, plant_id, plan_date, shift, variety, planned_paddy_mt, target_yield_pct, created_by)
  VALUES ('e0000000-0000-4000-8000-0000000000b1', current_tenant(), 'e0000000-0000-4000-8000-0000000000a1', current_date + 2, 'B', '1121', 60, 62, 'x');
UPDATE production_plan SET planned_paddy_mt = 65 WHERE id = 'e0000000-0000-4000-8000-0000000000b1';
-- A shift already over cannot be planned.
DO $$ BEGIN
  INSERT INTO production_plan(tenant_id, plant_id, plan_date, shift, variety, planned_paddy_mt, target_yield_pct, created_by)
    VALUES (current_tenant(), 'e0000000-0000-4000-8000-0000000000a1', current_date - 2, 'A', '1121', 60, 62, 'x');
  RAISE EXCEPTION 'FAIL: a past shift planned';
EXCEPTION WHEN raise_exception THEN IF SQLERRM NOT LIKE '%has already ended%' THEN RAISE; END IF; END $$;
-- One plan per day, shift and variety.
DO $$ BEGIN
  INSERT INTO production_plan(tenant_id, plant_id, plan_date, shift, variety, planned_paddy_mt, target_yield_pct, created_by)
    VALUES (current_tenant(), 'e0000000-0000-4000-8000-0000000000a1', current_date + 2, 'B', '1121', 10, 62, 'x');
  RAISE EXCEPTION 'FAIL: two plans for one shift and variety';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
RESET ROLE;
-- A plan whose shift has ended cannot change or be removed (aged as the database owner, then tried as the app).
ALTER TABLE production_plan DISABLE TRIGGER production_plan_guard;
UPDATE production_plan SET plan_date = current_date - 3 WHERE id = 'e0000000-0000-4000-8000-0000000000b1';
ALTER TABLE production_plan ENABLE TRIGGER production_plan_guard;
SET ROLE millos_app;
SELECT set_config('app.tenant_id', 'e0000000-0000-4000-8000-000000000001', true);
DO $$ BEGIN
  UPDATE production_plan SET planned_paddy_mt = 40 WHERE id = 'e0000000-0000-4000-8000-0000000000b1';
  RAISE EXCEPTION 'FAIL: an ended shift''s plan changed';
EXCEPTION WHEN raise_exception THEN IF SQLERRM NOT LIKE '%cannot change after the shift has ended%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  DELETE FROM production_plan WHERE id = 'e0000000-0000-4000-8000-0000000000b1';
  RAISE EXCEPTION 'FAIL: an ended shift''s plan removed';
EXCEPTION WHEN raise_exception THEN IF SQLERRM NOT LIKE '%cannot change after the shift has ended%' THEN RAISE; END IF; END $$;
RESET ROLE;
ROLLBACK;
\echo 'PASS 99h_items_planning'
