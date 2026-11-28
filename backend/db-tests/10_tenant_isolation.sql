-- Two mills share the database; each must only ever see its own rows, enforced by the database, not the app.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'), ('22222222-2222-2222-2222-222222222222','MILLB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1'), ('bbbbbbbb-0000-0000-0000-000000000001','22222222-2222-2222-2222-222222222222','U1','Unit 1');
INSERT INTO party(id, tenant_id, kind, name) VALUES (gen_random_uuid(),'11111111-1111-1111-1111-111111111111','FARMER','Gurpreet Singh'), (gen_random_uuid(),'22222222-2222-2222-2222-222222222222','FARMER','Ramulu');

SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
SELECT pg_temp.check((SELECT count(*) FROM party) = 1, 'tenant A sees exactly its one party');
SELECT pg_temp.check((SELECT name FROM party) = 'Gurpreet Singh', 'tenant A sees its own party');
SELECT pg_temp.check((SELECT count(*) FROM plant) = 1, 'tenant A sees one plant');

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT name FROM party) = 'Ramulu', 'tenant B sees only its party');

-- Writing a row for another tenant is refused
DO $$ BEGIN
  INSERT INTO party(id, tenant_id, kind, name) VALUES (gen_random_uuid(),'11111111-1111-1111-1111-111111111111','FARMER','Intruder');
  RAISE EXCEPTION 'ASSERTION FAILED: cross-tenant insert was accepted';
EXCEPTION WHEN insufficient_privilege THEN NULL; END $$;

-- No tenant context: nothing is visible
SELECT set_config('app.tenant_id','', false);
SELECT pg_temp.check((SELECT count(*) FROM party) = 0, 'no tenant context sees no rows');

-- The application role cannot switch off row security
SELECT pg_temp.check(NOT (SELECT rolbypassrls FROM pg_roles WHERE rolname='millos_app'), 'app role cannot bypass RLS');
SELECT pg_temp.check(NOT (SELECT rolsuper FROM pg_roles WHERE rolname='millos_app'), 'app role is not superuser');

-- Every table with a tenant_id column has RLS enabled and forced
SET ROLE postgres;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
  JOIN information_schema.columns col ON col.table_schema=n.nspname AND col.table_name=c.relname AND col.column_name='tenant_id'
  WHERE n.nspname='public' AND c.relkind IN ('r','p') AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0,
  'all tenant tables have forced row-level security');

-- The platform operator role sees every mill through an explicit policy (works for Cloud SQL IAM users that are members),
-- and it does not depend on the BYPASSRLS attribute, which membership does not pass on.
SET ROLE postgres;
SELECT pg_temp.check(NOT (SELECT rolbypassrls FROM pg_roles WHERE rolname='millos_platform'), 'platform role does not rely on BYPASSRLS');
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='iam_worker_test') THEN CREATE ROLE iam_worker_test NOLOGIN; END IF; END $$;
GRANT millos_platform TO iam_worker_test;
SET ROLE iam_worker_test;
SELECT set_config('app.tenant_id','', false);
SELECT pg_temp.check((SELECT count(*) FROM party) = 2, 'a member of millos_platform sees all mills');
SELECT pg_temp.check((SELECT count(*) FROM tenant) = 2, 'a member of millos_platform sees all tenants');
SET ROLE postgres;
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='iam_api_test') THEN CREATE ROLE iam_api_test NOLOGIN; END IF; END $$;
GRANT millos_app TO iam_api_test;
SET ROLE iam_api_test;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
SELECT pg_temp.check((SELECT count(*) FROM party) = 1, 'a member of millos_app is still tenant-scoped');

-- A mill cannot point its rows at another mill's plant (FK checks skip RLS; V8 composite keys close this).
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
DO $$ BEGIN
  INSERT INTO gate_token(tenant_id, plant_id, token_no, vehicle_no, driver_name, party_name, purchase_type, bags, stage)
  VALUES ('11111111-1111-1111-1111-111111111111','bbbbbbbb-0000-0000-0000-000000000001', 1, 'TS01X', 'd', 'p', 'DIRECT', 1, 'GATE_ENTRY');
  RAISE EXCEPTION 'ASSERTION FAILED: gate token on another mill''s plant was accepted';
EXCEPTION WHEN foreign_key_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
  VALUES ('11111111-1111-1111-1111-111111111111','bbbbbbbb-0000-0000-0000-000000000001', 'Silo', 'PADDY', 'RECEIPT', 1, 'x');
  RAISE EXCEPTION 'ASSERTION FAILED: stock movement on another mill''s plant was accepted';
EXCEPTION WHEN foreign_key_violation THEN NULL; END $$;
SET ROLE postgres;
