-- Demo mills and branding (V27): the seed runs for the platform only, into a new mill only, within that mill.
\set ON_ERROR_STOP 1
BEGIN;
INSERT INTO tenant(id, code, name, status) VALUES ('d0000000-0000-4000-8000-000000000001', 'DEMOT', 'Demo test mill', 'TRIAL'),
  ('d0000000-0000-4000-8000-000000000002', 'OTHRT', 'Other mill', 'ACTIVE');
INSERT INTO plant(tenant_id, code, name) VALUES ('d0000000-0000-4000-8000-000000000001', 'U1', 'Unit 1'), ('d0000000-0000-4000-8000-000000000002', 'U1', 'Unit 1');

SET ROLE millos_app;
DO $$ BEGIN
  PERFORM seed_demo_mill('d0000000-0000-4000-8000-000000000001', 'x');
  RAISE EXCEPTION 'FAIL: the app role could seed a demo mill';
EXCEPTION WHEN insufficient_privilege THEN NULL; END $$;
RESET ROLE;

SET ROLE millos_platform;
SELECT seed_demo_mill('d0000000-0000-4000-8000-000000000001', 'platform@millos');
RESET ROLE;
DO $$ DECLARE t uuid := 'd0000000-0000-4000-8000-000000000001'; BEGIN
  IF (SELECT count(*) FROM party WHERE tenant_id = t AND kind = 'CUSTOMER') <> 4 THEN RAISE EXCEPTION 'FAIL: demo customers'; END IF;
  IF (SELECT sum(qty_mt) FROM stock_ledger WHERE tenant_id = t) <> 574 THEN RAISE EXCEPTION 'FAIL: demo stock %', (SELECT sum(qty_mt) FROM stock_ledger WHERE tenant_id = t); END IF;
  IF (SELECT count(*) FROM worker WHERE tenant_id = t AND is_leader) <> 2 THEN RAISE EXCEPTION 'FAIL: one leader per demo gang'; END IF;
  IF NOT (SELECT demo FROM tenant WHERE id = t) THEN RAISE EXCEPTION 'FAIL: mill not marked demo'; END IF;
  IF audit_verify(t) IS NOT NULL THEN RAISE EXCEPTION 'FAIL: audit chain'; END IF;
END $$;

-- A second seed, or a seed into a mill with data, is refused.
SET ROLE millos_platform;
DO $$ BEGIN
  PERFORM seed_demo_mill('d0000000-0000-4000-8000-000000000001', 'x');
  RAISE EXCEPTION 'FAIL: seeded twice';
EXCEPTION WHEN raise_exception THEN IF SQLERRM NOT LIKE '%already has data%' THEN RAISE; END IF; END $$;
RESET ROLE;

-- Isolation: another mill sees none of the demo mill's rows; the demo mill sees its own.
SET ROLE millos_app;
SELECT set_config('app.tenant_id', 'd0000000-0000-4000-8000-000000000002', true);
DO $$ BEGIN IF (SELECT count(*) FROM party) + (SELECT count(*) FROM stock_ledger) + (SELECT count(*) FROM mill_branding) <> 0 THEN RAISE EXCEPTION 'FAIL: another mill sees demo rows'; END IF; END $$;
SELECT set_config('app.tenant_id', 'd0000000-0000-4000-8000-000000000001', true);
DO $$ BEGIN IF (SELECT count(*) FROM party) <> 13 OR (SELECT primary_color FROM mill_branding) <> '#b45309' THEN RAISE EXCEPTION 'FAIL: demo mill cannot see its own data'; END IF; END $$;
-- Branding rules: a colour is #rrggbb in lower case; tiles 1 to 12.
DO $$ BEGIN
  UPDATE mill_branding SET primary_color = 'red'; RAISE EXCEPTION 'FAIL: a colour name accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE mill_branding SET dashboard_tiles = '{}'; RAISE EXCEPTION 'FAIL: no tiles accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
RESET ROLE;
ROLLBACK;
\echo 'PASS 99g_platform'
