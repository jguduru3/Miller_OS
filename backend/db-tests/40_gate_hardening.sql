-- Signed weighbridge readings, private device keys, maker-checker on manual weights, approved cancellation.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1'),
                                                    ('bbbbbbbb-0000-0000-0000-000000000001','22222222-2222-2222-2222-222222222222','U1','Unit 1');
-- Known dev key for WB-1 at mill A (same vector as WeighbridgeReadingTest).
INSERT INTO device_secret(tenant_id, device_code, hmac_key)
  VALUES ('11111111-1111-1111-1111-111111111111','WB-1', convert_to('dev-weighbridge-key-WB-1-0123456789abcdef','UTF8'));
INSERT INTO device(tenant_id, plant_id, code, kind) VALUES ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','WB-1','WEIGHBRIDGE');

SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

-- The app role cannot read device keys at all.
DO $$ BEGIN
  PERFORM 1 FROM device_secret;
  RAISE EXCEPTION 'ASSERTION FAILED: app role read device_secret';
EXCEPTION WHEN insufficient_privilege THEN NULL; END $$;

-- The domain test vector verifies in the database: Java and PostgreSQL agree on the canonical form.
SELECT pg_temp.check(weighment_signature_ok('WB-1','7f3c2a10-0000-4000-8000-000000001025',28420,1764396000,'n0nce-0001',
  '6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5'), 'Java HMAC vector verifies in PostgreSQL');
SELECT pg_temp.check(NOT weighment_signature_ok('WB-1','7f3c2a10-0000-4000-8000-000000001025',28430,1764396000,'n0nce-0001',
  '6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5'), 'a changed weight does not verify');

INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
  VALUES ('7f3c2a10-0000-4000-8000-000000001025','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001',1025,'PB 10 AB 4521','Gurpreet','DIRECT','GROSS_WEIGHT'),
         ('7f3c2a10-0000-4000-8000-000000001026','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001',1026,'PB 10 AB 4522','Harjit','DIRECT','GROSS_WEIGHT');

-- An unsigned live weight from the application is refused.
DO $$ BEGIN
  INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id)
    VALUES (current_tenant(),'7f3c2a10-0000-4000-8000-000000001025','GROSS',28420,true,false,'WB-1');
  RAISE EXCEPTION 'ASSERTION FAILED: unsigned live weight accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- A correctly signed, fresh reading for this token is accepted.
CREATE TEMP TABLE sig AS SELECT extract(epoch FROM now())::bigint AS ep;
DO $$ DECLARE ep bigint := (SELECT ep FROM sig); s text;
BEGIN
  SET LOCAL ROLE postgres;
  s := encode(hmac(convert_to(concat_ws('|','millos-wb-v1','WB-1','7f3c2a10-0000-4000-8000-000000001025','28420',ep::text,'nonce-fresh-1'),'UTF8'),
       convert_to('dev-weighbridge-key-WB-1-0123456789abcdef','UTF8'),'sha256'),'hex');
  EXECUTE format('CREATE TEMP TABLE good_sig AS SELECT %L::text AS s', s);
  EXECUTE 'GRANT SELECT ON good_sig TO millos_app';
END $$;
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id, signature, signed_epoch, nonce)
  SELECT current_tenant(),'7f3c2a10-0000-4000-8000-000000001025','GROSS',28420,true,false,'WB-1', s, (SELECT ep FROM sig), 'nonce-fresh-1' FROM good_sig;
SELECT pg_temp.check((SELECT count(*) FROM weighment) = 1, 'signed reading stored');
SELECT pg_temp.check((SELECT last_seen_at FROM device WHERE code = 'WB-1') IS NOT NULL, 'a signed reading marks the weighbridge as seen');
SELECT pg_temp.check(device_is_active('WB-1'), 'WB-1 has an active key');
CREATE TEMP TABLE seen_before AS SELECT last_seen_at AS t FROM device WHERE code = 'WB-1';

-- The same signed reading cannot be replayed, and cannot be moved to another token.
DO $$ BEGIN
  INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id, signature, signed_epoch, nonce)
    SELECT current_tenant(),'7f3c2a10-0000-4000-8000-000000001025','TARE',28420,true,false,'WB-1', s, (SELECT ep FROM sig), 'nonce-fresh-1' FROM good_sig;
  RAISE EXCEPTION 'ASSERTION FAILED: replayed reading accepted';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id, signature, signed_epoch, nonce)
    SELECT current_tenant(),'7f3c2a10-0000-4000-8000-000000001026','GROSS',28420,true,false,'WB-1', s, (SELECT ep FROM sig), 'nonce-other-2' FROM good_sig;
  RAISE EXCEPTION 'ASSERTION FAILED: reading moved to another token';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- A stale signed reading is refused even when the signature is right.
DO $$ BEGIN
  INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id, signature, signed_epoch, nonce)
    VALUES (current_tenant(),'7f3c2a10-0000-4000-8000-000000001025','TARE',28420,true,false,'WB-1',
            '6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5',1764396000,'n0nce-0001');
  RAISE EXCEPTION 'ASSERTION FAILED: stale reading accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- Mill B cannot use mill A's weighbridge key.
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check(NOT weighment_signature_ok('WB-1','7f3c2a10-0000-4000-8000-000000001025',28420,1764396000,'n0nce-0001',
  '6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5'), 'another mill cannot verify with mill A key');
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

-- Registering a device returns a key once; revoking it stops verification.
SELECT pg_temp.check(length(device_register('aaaaaaaa-0000-0000-0000-000000000001','WB-2')) = 64, 'device key is 32 random bytes');
SELECT pg_temp.check((SELECT count(*) FROM device WHERE code = 'WB-2') = 1, 'device row created');
DO $$ BEGIN
  PERFORM device_register('bbbbbbbb-0000-0000-0000-000000000001','WB-9');
  RAISE EXCEPTION 'ASSERTION FAILED: registered a device on another mill''s plant';
EXCEPTION WHEN foreign_key_violation THEN NULL; END $$;
SELECT pg_temp.check(device_revoke('WB-1'), 'device revoked');
SELECT pg_temp.check(NOT weighment_signature_ok('WB-1','7f3c2a10-0000-4000-8000-000000001025',28420,1764396000,'n0nce-0001',
  '6532114a9d143350ca29d0a360c3b5abe60de752d4581b2dcd58226ca49767b5'), 'revoked key no longer verifies');
SELECT pg_temp.check(NOT device_is_active('WB-1') AND device_is_active('WB-2'), 'revocation shows as inactive; WB-2 still active');

-- A mill that has not installed signing can opt out explicitly.
INSERT INTO tenant_setting(tenant_id, key, value, updated_by) VALUES (current_tenant(),'weighbridge','{"requireSignedReadings": false}','owner');
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id)
  VALUES (current_tenant(),'7f3c2a10-0000-4000-8000-000000001026','GROSS',30100,true,false,'WB-1');
SELECT pg_temp.check((SELECT last_seen_at FROM device WHERE code = 'WB-1') = (SELECT t FROM seen_before), 'an unsigned reading does not count as the weighbridge being seen');

-- Maker-checker: a manual weight cannot be approved by the person who entered it, and blocks the bill until approved.
UPDATE gate_token SET manual_pending = true, manual_entered_by = 'sukhdev', stage = 'BILLING' WHERE token_no = 1026;
DO $$ BEGIN
  UPDATE gate_token SET manual_pending = false, manual_approved_by = 'sukhdev' WHERE token_no = 1026;
  RAISE EXCEPTION 'ASSERTION FAILED: self-approval accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, net_payable)
    VALUES (current_tenant(),'7f3c2a10-0000-4000-8000-000000001026','PB-U1-1026',100,4000,400000,400000);
  RAISE EXCEPTION 'ASSERTION FAILED: bill created over an unapproved manual weight';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE gate_token SET manual_pending = false, manual_approved_by = 'shalender' WHERE token_no = 1026;
INSERT INTO purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, net_payable, moisture_pct, fm_pct, plant_id)
  VALUES (current_tenant(),'7f3c2a10-0000-4000-8000-000000001026','PB-U1-1026',100,4000,400000,400000,17.5,0.6,'aaaaaaaa-0000-0000-0000-000000000001');

-- Cancellation needs a reason.
DO $$ BEGIN
  UPDATE gate_token SET stage = 'CANCELLED' WHERE token_no = 1025;
  RAISE EXCEPTION 'ASSERTION FAILED: cancellation without reason accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE gate_token SET stage = 'CANCELLED', cancel_reason = 'Vehicle left without unloading' WHERE token_no = 1025;

-- Every table the app can see is still forced under row-level security; new tables did not escape it.
RESET ROLE;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
  WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0, 'every tenant table forces RLS');
