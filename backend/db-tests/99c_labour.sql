-- Labour: claimed bags above the record need a reason; periods do not overlap; the preparer cannot approve; approved
-- periods lock attendance and piece work; approved lines change only to record payment; cash over ₹10,000 refused.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO gang(id, tenant_id, plant_id, name, created_by) VALUES ('c1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','Mallesh gang','owner');
INSERT INTO worker(id, tenant_id, plant_id, code, name, kind, daily_rate, gang_id, is_leader, created_by) VALUES
  ('d1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','W1','Mallesh','HAMALI',NULL,'c1000000-0000-0000-0000-000000000001',true,'owner'),
  ('d1000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','W2','Ramulu','CASUAL',500,NULL,false,'owner');
DO $$ BEGIN
  INSERT INTO worker(tenant_id, plant_id, code, name, kind, created_by) VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','W3','No rate','CASUAL','owner');
  RAISE EXCEPTION 'ASSERTION FAILED: casual worker without a daily rate';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Claimed bags above the record (by more than 5%) need a reason.
DO $$ BEGIN
  INSERT INTO piece_work(tenant_id, plant_id, gang_id, work_date, activity, bags, rate_per_bag, amount, recorded_bags, recorded_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','c1000000-0000-0000-0000-000000000001', current_date - 3,'UNLOAD',500,6,3000,400,'store');
  RAISE EXCEPTION 'ASSERTION FAILED: inflated claim without reason';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO piece_work(tenant_id, plant_id, gang_id, work_date, activity, bags, rate_per_bag, amount, recorded_bags, recorded_by)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','c1000000-0000-0000-0000-000000000001', current_date - 3,'UNLOAD',420,6,2520,400,'store');
INSERT INTO attendance(tenant_id, worker_id, work_date, status, marked_by) VALUES
  (current_tenant(),'d1000000-0000-0000-0000-000000000001', current_date - 3,'P','store'), (current_tenant(),'d1000000-0000-0000-0000-000000000002', current_date - 3,'P','store');

-- A sheet: the preparer cannot approve; periods do not overlap.
INSERT INTO wage_sheet(id, tenant_id, plant_id, from_date, to_date, prepared_by) VALUES ('e1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001', current_date - 6, current_date,'accountant');
INSERT INTO wage_line(sheet_id, tenant_id, worker_id, days, time_wages, piece_wages, gross, pf_employee, pf_employer, esi_employee, esi_employer, advance_recovered, net, below_minimum) VALUES
  ('e1000000-0000-0000-0000-000000000001', current_tenant(),'d1000000-0000-0000-0000-000000000001',1,0,2520,2520,0,0,0,0,0,2520,false),
  ('e1000000-0000-0000-0000-000000000001', current_tenant(),'d1000000-0000-0000-0000-000000000002',1,500,0,500,0,0,0,0,0,500,false);
DO $$ BEGIN
  INSERT INTO wage_sheet(tenant_id, plant_id, from_date, to_date, prepared_by) VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001', current_date - 2, current_date + 4,'accountant');
  RAISE EXCEPTION 'ASSERTION FAILED: overlapping wage sheet';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE wage_sheet SET status = 'APPROVED', approved_by = 'accountant', approved_at = now();
  RAISE EXCEPTION 'ASSERTION FAILED: preparer approved own sheet';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE wage_sheet SET status = 'APPROVED', approved_by = 'owner', approved_at = now();

-- Approved period: attendance and piece work locked; lines change only to record payment; cash over ₹10,000 refused.
DO $$ BEGIN
  UPDATE attendance SET status = 'A' WHERE work_date = current_date - 3;
  RAISE EXCEPTION 'ASSERTION FAILED: attendance changed after approval';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO piece_work(tenant_id, plant_id, gang_id, work_date, activity, bags, rate_per_bag, amount, recorded_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','c1000000-0000-0000-0000-000000000001', current_date - 1,'STACK',100,3,300,'store');
  RAISE EXCEPTION 'ASSERTION FAILED: piece work added to an approved period';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE wage_line SET net = 9999 WHERE worker_id = 'd1000000-0000-0000-0000-000000000002';
  RAISE EXCEPTION 'ASSERTION FAILED: approved line edited';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE wage_line SET net = 9999, paid_mode = 'BANK', paid_reference = 'UTR123456', paid_on = current_date, paid_by = 'acct' WHERE worker_id = 'd1000000-0000-0000-0000-000000000001';
  RAISE EXCEPTION 'ASSERTION FAILED: amount changed while recording the payment';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE wage_line SET paid_mode = 'BANK', paid_reference = '12', paid_on = current_date, paid_by = 'acct' WHERE worker_id = 'd1000000-0000-0000-0000-000000000001';
  RAISE EXCEPTION 'ASSERTION FAILED: bank payment without a reference';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE wage_line SET paid_mode = 'CASH', paid_on = current_date, paid_by = 'acct' WHERE worker_id = 'd1000000-0000-0000-0000-000000000002';
DO $$ BEGIN
  UPDATE wage_line SET paid_mode = 'BANK', paid_reference = 'UTR123456' WHERE worker_id = 'd1000000-0000-0000-0000-000000000002';
  RAISE EXCEPTION 'ASSERTION FAILED: payment recorded twice';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  DELETE FROM wage_sheet;
  RAISE EXCEPTION 'ASSERTION FAILED: approved sheet deleted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Advances outstanding: given less recovered in approved sheets.
INSERT INTO worker_advance(tenant_id, worker_id, given_on, amount, mode, reason, given_by) VALUES (current_tenant(),'d1000000-0000-0000-0000-000000000002', current_date,1500,'CASH','Festival advance','owner');
SELECT pg_temp.check((SELECT outstanding FROM worker_advance_outstanding WHERE worker_id = 'd1000000-0000-0000-0000-000000000002') = 1500, 'advance outstanding');

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM worker) + (SELECT count(*) FROM wage_sheet) + (SELECT count(*) FROM attendance) = 0, 'mill B sees nothing');
RESET ROLE;
