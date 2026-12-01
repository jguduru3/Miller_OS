-- Energy: readings in date order and forward only, never changed; units via the multiplying factor; diesel only on a
-- generator; a replaced meter takes no readings; energy_day prefers meters over the older daily table, without double counting.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO energy_meter(id, tenant_id, plant_id, code, kind, consumer_no, multiplier, opening_kwh, created_by) VALUES
  ('e1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','HT-1','GRID','521-HT-0042',200,12500,'owner'),
  ('e1000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','SOL-1','SOLAR',NULL,1,0,'owner');
INSERT INTO energy_meter_reading(tenant_id, meter_id, reading_date, register_kwh, read_by) VALUES
  (current_tenant(),'e1000000-0000-0000-0000-000000000001', current_date - 2, 12540, 'op'),
  (current_tenant(),'e1000000-0000-0000-0000-000000000001', current_date - 1, 12582, 'op'),
  (current_tenant(),'e1000000-0000-0000-0000-000000000002', current_date - 1, 1900, 'op');
SELECT pg_temp.check((SELECT kwh FROM energy_meter_units WHERE reading_date = current_date - 2 AND kind = 'GRID') = 8000, 'first reading: (12540 - opening 12500) x 200 = 8,000 kWh');
SELECT pg_temp.check((SELECT kwh FROM energy_meter_units WHERE reading_date = current_date - 1 AND kind = 'GRID') = 8400, 'next day: 42 x 200 = 8,400 kWh');

DO $$ BEGIN
  INSERT INTO energy_meter_reading(tenant_id, meter_id, reading_date, register_kwh, read_by) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000001', current_date, 12581, 'op');
  RAISE EXCEPTION 'ASSERTION FAILED: meter went back';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO energy_meter_reading(tenant_id, meter_id, reading_date, register_kwh, read_by) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000001', current_date - 3, 12510, 'op');
  RAISE EXCEPTION 'ASSERTION FAILED: reading out of date order';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO energy_meter_reading(tenant_id, meter_id, reading_date, register_kwh, diesel_litres, read_by) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000002', current_date, 1950, 20, 'op');
  RAISE EXCEPTION 'ASSERTION FAILED: diesel on a solar meter';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE energy_meter_reading SET register_kwh = 99999;
  RAISE EXCEPTION 'ASSERTION FAILED: reading changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- The older daily table still counts for days without meter readings, and never twice.
INSERT INTO energy_reading(tenant_id, plant_id, reading_date, solar_kwh, grid_kwh) VALUES
  (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001', current_date - 1, 999, 999),
  (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001', current_date - 9, 500, 7000);
SELECT pg_temp.check((SELECT grid_kwh FROM energy_day WHERE reading_date = current_date - 1) = 8400 AND (SELECT count(*) FROM energy_day WHERE reading_date = current_date - 1) = 1,
  'a metered day uses the meters only');
SELECT pg_temp.check((SELECT grid_kwh + solar_kwh FROM energy_day WHERE reading_date = current_date - 9) = 7500, 'an older day without meters still counts');

-- A replaced meter needs a reason and takes no more readings.
DO $$ BEGIN
  UPDATE energy_meter SET status = 'REPLACED' WHERE code = 'HT-1';
  RAISE EXCEPTION 'ASSERTION FAILED: replaced without reason';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE energy_meter SET status = 'REPLACED', replaced_reason = 'Burnt in storm; DISCOM fitted a new meter' WHERE code = 'HT-1';
DO $$ BEGIN
  INSERT INTO energy_meter_reading(tenant_id, meter_id, reading_date, register_kwh, read_by) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000001', current_date, 12600, 'op');
  RAISE EXCEPTION 'ASSERTION FAILED: reading on a replaced meter';
EXCEPTION WHEN check_violation THEN NULL; END $$;

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM energy_meter) + (SELECT count(*) FROM energy_day) + (SELECT count(*) FROM energy_meter_units) = 0, 'mill B sees nothing');
RESET ROLE;
