-- QC lab: results immutable, QC hold on a failed lot blocks it feeding the next step until a re-test passes or a
-- concession is recorded; concessions need a real reason and are one per failed test.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

INSERT INTO qc_spec(id, tenant_id, code, name, limits, created_by)
  VALUES ('5bec0000-0000-0000-0000-000000000001', current_tenant(), 'BASMATI-EXPORT', 'Export basmati',
          '[{"parameter":"brokenPct","max":5,"severity":"FAIL"}]', 'lab');
INSERT INTO production_lot(id, tenant_id, plant_id, lot_no, kind, status)
  VALUES ('f0000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','SRTX-U1-0001','SORTEX','OPEN'),
         ('f0000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','PACK-U1-0001','PACKING','OPEN');
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Godown A','RICE-HEAD-1121','RECEIPT',50,'seed');

SELECT pg_temp.check(qc_lot_state('f0000000-0000-0000-0000-000000000001') = 'NOT_TESTED', 'untested lot');

-- Failed test: the sortex lot is held and cannot feed packing.
INSERT INTO qc_test(id, tenant_id, lot_id, plant_id, spec_id, report_no, results, verdict, tested_by, tested_at)
  VALUES ('9c000000-0000-0000-0000-000000000001', current_tenant(),'f0000000-0000-0000-0000-000000000001','aaaaaaaa-0000-0000-0000-000000000001',
          '5bec0000-0000-0000-0000-000000000001','QC0001','{"brokenPct":5.6}','FAIL','lab', now() - interval '2 hours');
SELECT pg_temp.check(qc_lot_state('f0000000-0000-0000-0000-000000000001') = 'HELD', 'failed lot is held');
DO $$ BEGIN
  INSERT INTO lot_movement(tenant_id, lot_id, kind, kg, location, item, source_lot_id, actor)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000002','INPUT',1000,'Godown A','RICE-HEAD-1121','f0000000-0000-0000-0000-000000000001','packer');
  RAISE EXCEPTION 'ASSERTION FAILED: held lot fed packing';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- Results cannot be edited or deleted.
DO $$ BEGIN
  UPDATE qc_test SET verdict = 'PASS';
  RAISE EXCEPTION 'ASSERTION FAILED: result edited';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  DELETE FROM qc_test;
  RAISE EXCEPTION 'ASSERTION FAILED: result deleted';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- A concession needs a real reason, and one failed test takes one concession.
DO $$ BEGIN
  INSERT INTO qc_release(tenant_id, lot_id, test_id, released_by, reason)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','9c000000-0000-0000-0000-000000000001','owner','ok');
  RAISE EXCEPTION 'ASSERTION FAILED: concession without reason';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO qc_release(tenant_id, lot_id, test_id, released_by, reason)
  VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','9c000000-0000-0000-0000-000000000001','owner','Buyer accepted 5.6% broken by email');
SELECT pg_temp.check(qc_lot_state('f0000000-0000-0000-0000-000000000001') = 'RELEASED_UNDER_CONCESSION', 'released under concession');
DO $$ BEGIN
  INSERT INTO qc_release(tenant_id, lot_id, test_id, released_by, reason)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','9c000000-0000-0000-0000-000000000001','owner','Second concession for the same test');
  RAISE EXCEPTION 'ASSERTION FAILED: two concessions for one test';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
INSERT INTO lot_movement(tenant_id, lot_id, kind, kg, location, item, source_lot_id, actor)
  VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000002','INPUT',1000,'Godown A','RICE-HEAD-1121','f0000000-0000-0000-0000-000000000001','packer');

-- A newer failed re-test holds the lot again (the concession was for the earlier test); a passing re-test releases it.
INSERT INTO qc_test(id, tenant_id, lot_id, plant_id, report_no, results, verdict, tested_by, retest_of, tested_at)
  VALUES ('9c000000-0000-0000-0000-000000000002', current_tenant(),'f0000000-0000-0000-0000-000000000001','aaaaaaaa-0000-0000-0000-000000000001',
          'QC0002','{"brokenPct":6.1}','FAIL','lab','9c000000-0000-0000-0000-000000000001', now() - interval '1 hour');
SELECT pg_temp.check(qc_lot_state('f0000000-0000-0000-0000-000000000001') = 'HELD', 'newer failure holds again');
INSERT INTO qc_test(id, tenant_id, lot_id, plant_id, report_no, results, verdict, tested_by, retest_of, tested_at)
  VALUES ('9c000000-0000-0000-0000-000000000003', current_tenant(),'f0000000-0000-0000-0000-000000000001','aaaaaaaa-0000-0000-0000-000000000001',
          'QC0003','{"brokenPct":4.2}','PASS','lab','9c000000-0000-0000-0000-000000000002', now());
SELECT pg_temp.check(qc_lot_state('f0000000-0000-0000-0000-000000000001') = 'RELEASED', 'passing re-test releases');

-- Another mill sees no specs, tests or concessions.
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM qc_spec) + (SELECT count(*) FROM qc_test) + (SELECT count(*) FROM qc_release) = 0, 'mill B sees nothing');

RESET ROLE;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
  WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0, 'every tenant table forces RLS');
