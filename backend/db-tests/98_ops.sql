-- Operations: the integrity report finds planted problems in any mill, retention prunes only old working data, and only
-- the platform role may run either.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');

-- A healthy database reports nothing.
SET ROLE millos_platform;
SELECT pg_temp.check((SELECT count(*) FROM ops_integrity_report()) = 0, 'clean database: no problems reported');

-- The application role cannot run either function.
SET ROLE millos_app;
DO $$ BEGIN
  PERFORM retention_prune(false);
  RAISE EXCEPTION 'ASSERTION FAILED: application role ran retention';
EXCEPTION WHEN insufficient_privilege THEN NULL; END $$;
DO $$ BEGIN
  PERFORM ops_integrity_report();
  RAISE EXCEPTION 'ASSERTION FAILED: application role ran the integrity report';
EXCEPTION WHEN insufficient_privilege THEN NULL; END $$;

-- Plant problems the way a careless manual fix would (as the owner, bypassing the rules), in mill B.
SET ROLE postgres;
ALTER TABLE stock_ledger DISABLE TRIGGER USER;
INSERT INTO plant(id, tenant_id, code, name) VALUES ('bbbbbbbb-0000-0000-0000-000000000001','22222222-2222-2222-2222-222222222222','U1','Unit 1');
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
  VALUES ('22222222-2222-2222-2222-222222222222','bbbbbbbb-0000-0000-0000-000000000001','Silo 1','PADDY-1121','ISSUE',-5,'bad manual fix');
ALTER TABLE stock_ledger ENABLE TRIGGER USER;
ALTER TABLE energy_reading NO FORCE ROW LEVEL SECURITY;
SET ROLE millos_platform;
SELECT pg_temp.check((SELECT count(*) FROM ops_integrity_report() WHERE check_name = 'negative_stock' AND tenant_id = '22222222-2222-2222-2222-222222222222') = 1, 'negative stock in mill B found');
SELECT pg_temp.check((SELECT count(*) FROM ops_integrity_report() WHERE check_name = 'row_level_security' AND detail LIKE '%energy_reading%') = 1, 'table without forced RLS found');
SET ROLE postgres;
ALTER TABLE energy_reading FORCE ROW LEVEL SECURITY;

-- Retention: only published outbox events older than 30 days, and AI predictions older than 400 days.
INSERT INTO outbox_event(tenant_id, aggregate_ref, event_type, payload, created_at, published_at) VALUES
  ('11111111-1111-1111-1111-111111111111','a','x','{}', now() - interval '60 days', now() - interval '59 days'),
  ('22222222-2222-2222-2222-222222222222','b','x','{}', now() - interval '60 days', now() - interval '59 days'),
  ('11111111-1111-1111-1111-111111111111','c','x','{}', now() - interval '60 days', NULL),
  ('11111111-1111-1111-1111-111111111111','d','x','{}', now() - interval '5 days', now() - interval '5 days');
INSERT INTO ai_prediction(tenant_id, model, model_version, subject_type, subject_ref, prediction, created_at) VALUES
  ('11111111-1111-1111-1111-111111111111','m','1','lot','l1','{}', now() - interval '500 days'),
  ('11111111-1111-1111-1111-111111111111','m','1','lot','l2','{}', now() - interval '10 days');
SET ROLE millos_platform;
CREATE TEMP TABLE before_counts AS SELECT (SELECT count(*) FROM outbox_event) AS o, (SELECT count(*) FROM ai_prediction) AS a;
SELECT pg_temp.check((SELECT rows FROM retention_prune(true) WHERE table_name = 'outbox_event') = 2, 'dry run counts both mills'' old published events');
SELECT pg_temp.check((SELECT count(*) FROM outbox_event) = (SELECT o FROM before_counts) AND (SELECT count(*) FROM ai_prediction) = (SELECT a FROM before_counts), 'dry run deletes nothing');
SELECT pg_temp.check((SELECT sum(rows) FROM retention_prune(false)) = 3, 'pruned 2 old events and 1 old prediction');
SELECT pg_temp.check((SELECT count(*) FROM outbox_event) = (SELECT o FROM before_counts) - 2, 'events: exactly the two old published ones gone');
SELECT pg_temp.check(EXISTS (SELECT 1 FROM outbox_event WHERE aggregate_ref = 'c'), 'an unpublished event is never pruned, however old');
SELECT pg_temp.check(EXISTS (SELECT 1 FROM outbox_event WHERE aggregate_ref = 'd'), 'a recent published event is kept');
SELECT pg_temp.check((SELECT count(*) FROM ai_prediction) = (SELECT a FROM before_counts) - 1, 'only the 500-day-old prediction pruned');
SELECT pg_temp.check((SELECT count(*) FROM ops_integrity_report() WHERE check_name = 'outbox_backlog') = 1, 'an event unpublished for over an hour is reported');
RESET ROLE;

-- Partitions: next two months created ahead, row-level security on each, idempotent, rows for next month land there.
SET ROLE millos_platform;
SELECT pg_temp.check((SELECT count(*) FROM ops_ensure_partitions(2)) = 4, 'two future months created for gate_event and stock_ledger');
SELECT pg_temp.check((SELECT count(*) FROM ops_ensure_partitions(2)) = 0, 'running again creates nothing');
SELECT pg_temp.check((SELECT count(*) FROM ops_integrity_report() WHERE check_name = 'row_level_security') = 0, 'new partitions have row-level security forced');
SET ROLE postgres;
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference, occurred_at)
  VALUES ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','RECEIPT',10,'next month', date_trunc('month', now()) + interval '1 month 3 days');
SELECT pg_temp.check((SELECT count(*) FROM stock_ledger WHERE reference = 'next month') = 1
  AND (SELECT tableoid::regclass::text FROM stock_ledger WHERE reference = 'next month') LIKE 'stock_ledger_y%', 'a row for next month lands in its partition');
-- Mill B cannot read mill A's row by going to the partition directly.
SET ROLE millos_app;
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
DO $$ DECLARE n bigint; p text; BEGIN
  SELECT format('stock_ledger_y%sm%s', to_char(date_trunc('month', now()) + interval '1 month', 'YYYY'), to_char(date_trunc('month', now()) + interval '1 month', 'MM')) INTO p;
  EXECUTE format('SELECT count(*) FROM %I', p) INTO n;
  IF n <> 0 THEN RAISE EXCEPTION 'ASSERTION FAILED: another mill read the partition directly'; END IF;
END $$;
RESET ROLE;
