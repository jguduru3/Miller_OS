-- CMR: trucks tied to agreements, paddy received from the weighbridge, rice only from QC-released lots, the depot's result
-- recorded once with a reason for rejection, a rejected note re-delivered once, notes never edited or deleted.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO tenant_setting(tenant_id, key, value, updated_by) VALUES (current_tenant(),'weighbridge','{"requireSignedReadings": false}','owner');

DO $$ BEGIN
  INSERT INTO cmr_agreement(tenant_id, state_code, season, agency, rice_type, paddy_allotted_mt, outturn_pct, deadline)
    VALUES (current_tenant(),'36','Kharif 2026-27','TSCSC','Parboiled',5000,68,current_date + 60);
  RAISE EXCEPTION 'ASSERTION FAILED: unknown rice type accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO cmr_agreement(id, tenant_id, state_code, season, agency, rice_type, paddy_allotted_mt, outturn_pct, frk_rice_kg_per_kernel_kg, deadline, paddy_received_mt)
  VALUES ('c0000000-0000-0000-0000-000000000001', current_tenant(),'36','Kharif 2026-27','TSCSC','RAW',5000,67,100,current_date + 60, 100);

-- A CMR truck needs its agreement; another truck cannot carry one.
DO $$ BEGIN
  INSERT INTO gate_token(tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001',1,'TS 05 UB 1','Civil Supplies','CMR','GATE_ENTRY');
  RAISE EXCEPTION 'ASSERTION FAILED: CMR truck without agreement';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO gate_token(tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage, cmr_agreement_id)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001',1,'TS 05 UB 1','Ramulu','DIRECT','GATE_ENTRY','c0000000-0000-0000-0000-000000000001');
  RAISE EXCEPTION 'ASSERTION FAILED: purchase truck carrying a CMR agreement';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Paddy received: 100 MT opening + 22.4 MT net from a weighed truck; a rejected truck does not count.
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage, cmr_agreement_id, reject_reason) VALUES
  ('7f3c2a10-0000-4000-8000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001',1,'TS 05 UB 1','Civil Supplies','CMR','BILLING','c0000000-0000-0000-0000-000000000001', NULL),
  ('7f3c2a10-0000-4000-8000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001',2,'TS 05 UB 2','Civil Supplies','CMR','REJECTED','c0000000-0000-0000-0000-000000000001', 'Moisture 23%');
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id) VALUES
  (current_tenant(),'7f3c2a10-0000-4000-8000-000000000001','GROSS',33400,true,false,'WB-1'), (current_tenant(),'7f3c2a10-0000-4000-8000-000000000001','TARE',11000,true,false,'WB-1'),
  (current_tenant(),'7f3c2a10-0000-4000-8000-000000000002','GROSS',30000,true,false,'WB-1'), (current_tenant(),'7f3c2a10-0000-4000-8000-000000000002','TARE',10000,true,false,'WB-1');
SELECT pg_temp.check((SELECT received_mt FROM cmr_received) = 122.4, 'received = opening 100 MT + 22.4 MT weighed');

-- Rice leaves only from a QC-released lot.
INSERT INTO production_lot(id, tenant_id, plant_id, lot_no, kind, status, custody) VALUES ('f0000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','MILL-U1-0001','MILLING','CLOSED',true);
DO $$ BEGIN
  INSERT INTO cmr_ack(tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, frk_kg, delivered_on, lot_id)
    VALUES (current_tenant(),'c0000000-0000-0000-0000-000000000001','ACK-1','Depot 1','TS 05 UB 9',540,27,270,current_date,'f0000000-0000-0000-0000-000000000001');
  RAISE EXCEPTION 'ASSERTION FAILED: untested lot delivered';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO qc_test(tenant_id, lot_id, report_no, results, verdict, tested_by) VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','QC-U1-00001','{"brokenPct":20}','PASS','lab');
INSERT INTO cmr_ack(id, tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, frk_kg, delivered_on, lot_id) VALUES
  ('d0000000-0000-0000-0000-000000000001', current_tenant(),'c0000000-0000-0000-0000-000000000001','ACK-1','Depot 1','TS 05 UB 9',540,27,270,current_date,'f0000000-0000-0000-0000-000000000001');

-- The note is never edited; the result is recorded once; a rejection needs a reason.
DO $$ BEGIN
  UPDATE cmr_ack SET rice_mt = 26 WHERE ack_no = 'ACK-1';
  RAISE EXCEPTION 'ASSERTION FAILED: note edited';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE cmr_ack SET result = 'REJECTED' WHERE ack_no = 'ACK-1';
  RAISE EXCEPTION 'ASSERTION FAILED: rejection without reason';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE cmr_ack SET result = 'REJECTED', result_reason = 'Broken above 25%', result_by = 'store', result_at = now() WHERE ack_no = 'ACK-1';
DO $$ BEGIN
  UPDATE cmr_ack SET result = 'ACCEPTED' WHERE ack_no = 'ACK-1';
  RAISE EXCEPTION 'ASSERTION FAILED: result changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  DELETE FROM cmr_ack WHERE ack_no = 'ACK-1';
  RAISE EXCEPTION 'ASSERTION FAILED: note deleted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- A rejected note is re-delivered once.
INSERT INTO cmr_ack(tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, frk_kg, delivered_on, lot_id, redelivery_of)
  VALUES (current_tenant(),'c0000000-0000-0000-0000-000000000001','ACK-2','Depot 1','TS 05 UB 9',540,27,270,current_date,'f0000000-0000-0000-0000-000000000001','d0000000-0000-0000-0000-000000000001');
DO $$ BEGIN
  INSERT INTO cmr_ack(tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, frk_kg, delivered_on, lot_id, redelivery_of)
    VALUES (current_tenant(),'c0000000-0000-0000-0000-000000000001','ACK-3','Depot 1','TS 05 UB 9',540,27,270,current_date,'f0000000-0000-0000-0000-000000000001','d0000000-0000-0000-0000-000000000001');
  RAISE EXCEPTION 'ASSERTION FAILED: re-delivered twice';
EXCEPTION WHEN unique_violation THEN NULL; END $$;

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM cmr_agreement) + (SELECT count(*) FROM cmr_ack) + (SELECT count(*) FROM cmr_received) = 0, 'mill B sees nothing');
RESET ROLE;
