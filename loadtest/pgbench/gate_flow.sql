-- One complete paddy intake as the application performs it, under row-level security as millos_app.
-- 9 statements + 4 trigger-driven outbox writes + 1 hash-chained audit entry per transaction.
\set m random(1, 200)
\set k random(1, 281474976710655)
BEGIN;
SELECT set_config('app.tenant_id', '00000000-0000-0000-0000-' || lpad(:m::text, 12, '0'), true);
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
  VALUES (('ffffffff-0000-4000-8000-' || lpad(to_hex(:k::bigint), 12, '0'))::uuid, current_tenant(), ('aaaaaaaa-0000-0000-0000-' || lpad(:m::text, 12, '0'))::uuid,
          nextval('bench_token_seq'), 'TS 05 UB 1234', 'Farmer', 'DIRECT', 'GROSS_WEIGHT');
INSERT INTO gate_event(tenant_id, token_id, event_type, actor, detail)
  VALUES (current_tenant(), ('ffffffff-0000-4000-8000-' || lpad(to_hex(:k::bigint), 12, '0'))::uuid, 'quality.accepted', 'lab', 'moisture 17.2%');
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, device_id, idempotency_key)
  VALUES (current_tenant(), ('ffffffff-0000-4000-8000-' || lpad(to_hex(:k::bigint), 12, '0'))::uuid, 'GROSS', 28420, true, 'WB-1', 'wb:' || :k || ':g');
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, device_id, idempotency_key)
  VALUES (current_tenant(), ('ffffffff-0000-4000-8000-' || lpad(to_hex(:k::bigint), 12, '0'))::uuid, 'TARE', 9610, true, 'WB-1', 'wb:' || :k || ':t');
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, reference)
  VALUES (current_tenant(), ('aaaaaaaa-0000-0000-0000-' || lpad(:m::text, 12, '0'))::uuid, 'Silo 1', 'PADDY-1121', 'RECEIPT', 18.81, 560, 'token ' || :k);
SELECT audit_append('wb-op', 'weighment.tare', 'token ' || :k, NULL, '9610', NULL);
UPDATE gate_token SET stage = 'BILLING', version = version + 1, stage_at = now() WHERE id = ('ffffffff-0000-4000-8000-' || lpad(to_hex(:k::bigint), 12, '0'))::uuid;
COMMIT;
