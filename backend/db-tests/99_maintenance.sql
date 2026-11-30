-- Maintenance: tasks due one way, hour meters forward only, statutory certificates, breakdowns closed once, history kept.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO machine(id, tenant_id, plant_id, code, name, kind, line, created_by) VALUES
  ('e0000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','HUSK-1','Husker 1','HUSKER','Line 1','owner'),
  ('e0000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','BOIL-1','Boiler 1','BOILER',NULL,'owner');

-- A task falls due one way only.
DO $$ BEGIN
  INSERT INTO maintenance_task(tenant_id, machine_id, title, interval_days, interval_hours, created_by)
    VALUES (current_tenant(),'e0000000-0000-0000-0000-000000000001','Rolls', 30, 400,'owner');
  RAISE EXCEPTION 'ASSERTION FAILED: task due two ways';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO maintenance_task(id, tenant_id, machine_id, title, interval_hours, created_by) VALUES
  ('f0000000-0000-0000-0000-000000000001', current_tenant(),'e0000000-0000-0000-0000-000000000001','Change husker rubber rolls', 400,'owner');
INSERT INTO maintenance_task(id, tenant_id, machine_id, title, statutory, created_by) VALUES
  ('f0000000-0000-0000-0000-000000000002', current_tenant(),'e0000000-0000-0000-0000-000000000002','Boiler inspection (IBR)', true,'owner');

-- Hour meter forward only, never changed.
INSERT INTO machine_reading(tenant_id, machine_id, hours, read_by) VALUES (current_tenant(),'e0000000-0000-0000-0000-000000000001',1500,'op');
DO $$ BEGIN
  INSERT INTO machine_reading(tenant_id, machine_id, hours, read_by) VALUES (current_tenant(),'e0000000-0000-0000-0000-000000000001',1499,'op');
  RAISE EXCEPTION 'ASSERTION FAILED: meter went back';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE machine_reading SET hours = 2000;
  RAISE EXCEPTION 'ASSERTION FAILED: reading changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Work by hours carries the meter reading; statutory work its certificate; completions never change.
DO $$ BEGIN
  INSERT INTO maintenance_done(tenant_id, task_id, done_on, done_by) VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001', current_date,'mech');
  RAISE EXCEPTION 'ASSERTION FAILED: hours task without meter';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO maintenance_done(tenant_id, task_id, done_on, certificate_no, certificate_valid_to, done_by)
    VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000002', current_date, 'IBR/1', current_date,'mech');
  RAISE EXCEPTION 'ASSERTION FAILED: certificate not valid after the work';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO maintenance_done(tenant_id, task_id, done_on, certificate_no, certificate_valid_to, done_by)
  VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000002', current_date, 'IBR/TS/2026/1187', current_date + 365,'mech');
DO $$ BEGIN
  UPDATE maintenance_done SET certificate_valid_to = current_date + 3650;
  RAISE EXCEPTION 'ASSERTION FAILED: certificate extended by editing';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- One open breakdown per machine; closed once, with the fix, never changed or deleted.
INSERT INTO breakdown(id, tenant_id, machine_id, severity, description, started_at, reported_by)
  VALUES ('b0000000-0000-0000-0000-000000000001', current_tenant(),'e0000000-0000-0000-0000-000000000001','STOPPED','Rolls slipping, husking poor', now() - interval '3 hours','op');
DO $$ BEGIN
  INSERT INTO breakdown(tenant_id, machine_id, severity, description, started_at, reported_by)
    VALUES (current_tenant(),'e0000000-0000-0000-0000-000000000001','DEGRADED','Noise again', now(),'op');
  RAISE EXCEPTION 'ASSERTION FAILED: two open breakdowns on one machine';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE breakdown SET ended_at = now(), action = 'fixed', closed_by = 'mech', downtime_minutes = 180;
  RAISE EXCEPTION 'ASSERTION FAILED: closed without saying what was done';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE breakdown SET ended_at = now(), action = 'Replaced both rubber rolls', closed_by = 'mech', downtime_minutes = 180;
DO $$ BEGIN
  UPDATE breakdown SET action = 'Something else entirely';
  RAISE EXCEPTION 'ASSERTION FAILED: closed breakdown changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  DELETE FROM breakdown;
  RAISE EXCEPTION 'ASSERTION FAILED: breakdown deleted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM machine) + (SELECT count(*) FROM breakdown) + (SELECT count(*) FROM maintenance_done) = 0, 'mill B sees nothing');
RESET ROLE;
