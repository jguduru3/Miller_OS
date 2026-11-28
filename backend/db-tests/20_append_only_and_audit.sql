-- Weighments, gate events, stock ledger and audit are append-only; the audit trail is hash-chained.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
  VALUES ('cccccccc-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001',1021,'HR 26 CK 1190','Harjit Traders','BROKER','GROSS_WEIGHT');
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, reason, device_id)
  VALUES ('11111111-1111-1111-1111-111111111111','cccccccc-0000-0000-0000-000000000001','GROSS',34800,false,true,'Indicator display fault','WB-1');

-- manual weighment without a reason is refused by the database
DO $$ BEGIN
  INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, reason, device_id)
    VALUES ('11111111-1111-1111-1111-111111111111','cccccccc-0000-0000-0000-000000000001','TARE',11250,false,true,'','WB-1');
  RAISE EXCEPTION 'ASSERTION FAILED: manual weight without reason accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- an unstable live reading is refused
DO $$ BEGIN
  INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id)
    VALUES ('11111111-1111-1111-1111-111111111111','cccccccc-0000-0000-0000-000000000001','TARE',11250,false,false,'WB-1');
  RAISE EXCEPTION 'ASSERTION FAILED: unstable reading accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- weighments cannot be edited or deleted, even by the app
DO $$ BEGIN
  UPDATE weighment SET kg = 34900;
  RAISE EXCEPTION 'ASSERTION FAILED: weighment update accepted';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  DELETE FROM weighment;
  RAISE EXCEPTION 'ASSERTION FAILED: weighment delete accepted';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- audit entries chain by hash
SELECT audit_append('op04','weighment.manual','Token 1021','32450','34800','Indicator display fault');
SELECT audit_append('neha','bill.generate','PB-2318',NULL,'869590.80',NULL);
SELECT audit_append('owner','credit.raise','Metro','1.5Cr','2Cr','Approved');
SELECT pg_temp.check((SELECT count(*) FROM audit_log) = 3, 'three audit entries');
SELECT pg_temp.check(audit_verify('11111111-1111-1111-1111-111111111111') IS NULL, 'untouched chain verifies');

-- critical action without reason refused
DO $$ BEGIN
  PERFORM audit_append('op04','weighment.manual','Token 1022','1','2','');
  RAISE EXCEPTION 'ASSERTION FAILED: critical audit without reason accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- a superuser editing history is detected
SET ROLE postgres;
ALTER TABLE audit_log DISABLE TRIGGER audit_log_immutable;
UPDATE audit_log SET after_value = '1.00' WHERE seq = 2;
ALTER TABLE audit_log ENABLE TRIGGER audit_log_immutable;
SELECT pg_temp.check(audit_verify('11111111-1111-1111-1111-111111111111') = 2, 'tampering detected at entry 2');
