-- LOCAL DEVELOPMENT ONLY (loaded by the 'local' profile). Two mills: DEMO (rich history) and OTHER (to see isolation).
-- Dates are relative to now(), so the data always looks current.
INSERT INTO tenant(id, code, name, gstin, state_code, status, plan_code) VALUES
 ('d0000000-0000-4000-8000-000000000001', 'DEMO', 'Demo Rice Mill', '36AAACD1234E1Z5', '36', 'ACTIVE', 'CONTROL'),
 ('d0000000-0000-4000-8000-000000000002', 'OTHER', 'Other Mill (isolation check)', NULL, '36', 'ACTIVE', 'START');
INSERT INTO plant(id, tenant_id, code, name, capacity_mt_per_day) VALUES
 ('e0000000-0000-4000-8000-000000000001', 'd0000000-0000-4000-8000-000000000001', 'U1', 'Unit 1 · Miryalguda', 120),
 ('e0000000-0000-4000-8000-000000000002', 'd0000000-0000-4000-8000-000000000002', 'U1', 'Unit 1', 60);
INSERT INTO tenant_setting(tenant_id, key, value, updated_by) VALUES
 ('d0000000-0000-4000-8000-000000000001', 'purchase', '{"moistureStandardPct":17,"moistureRejectPct":21,"foreignMatterStandardPct":1,"bagWeightKg":0.65,"hamaliPerBag":6,"hamaliBorneBy":"MILL","brokerCommissionPct":2.5}', 'seed'),
 ('d0000000-0000-4000-8000-000000000001', 'targets', '{"headRiceYieldPct":52,"brokenSpecPct":5,"kwhPerMt":50}', 'seed');
INSERT INTO party(tenant_id, kind, name, phone) VALUES
 ('d0000000-0000-4000-8000-000000000001','FARMER','Ramulu Goud','9849012345'), ('d0000000-0000-4000-8000-000000000001','BROKER','Sai Krishna Traders','9848022334'),
 ('d0000000-0000-4000-8000-000000000001','AGENCY','State Civil Supplies Corporation',NULL), ('d0000000-0000-4000-8000-000000000002','FARMER','Other Farmer','9000000000');

-- 60 days of stock movements at Unit 1
INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, rate_per_qtl, reference, occurred_at)
SELECT 'd0000000-0000-4000-8000-000000000001','e0000000-0000-4000-8000-000000000001', loc, 'PADDY-BPT5204', 'OPENING', qty, 2300, 'opening', now() - interval '61 days'
FROM (VALUES ('Silo 1', 1800::numeric), ('Silo 2', 1250), ('Silo 3', 900)) v(loc, qty);

INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, rate_per_qtl, reference, occurred_at)
SELECT 'd0000000-0000-4000-8000-000000000001','e0000000-0000-4000-8000-000000000001', x.loc, x.item, x.mv, round(x.qty, 3), x.bags, x.rate, x.ref, now() - (d || ' days')::interval + x.h * interval '1 hour'
FROM generate_series(1, 60) d,
LATERAL (SELECT (88 + 9 * sin(d / 3.0))::numeric AS milled, (0.515 + 0.012 * sin(d / 5.0))::numeric AS hry) base,
LATERAL (VALUES
  ('Silo 1', 'PADDY-BPT5204', 'RECEIPT', base.milled * 1.05, 2800, 2300::numeric, 'Gate receipts day ' || d, 2),
  ('Silo 1', 'PADDY-BPT5204', 'CONSUMPTION', -base.milled, NULL, NULL, 'Milling day ' || d, 6),
  ('Godown A', 'RICE-HEAD', 'OUTPUT', base.milled * base.hry, (base.milled * base.hry * 40)::int, NULL, 'Milling day ' || d, 7),
  ('Godown B', 'RICE-BROKEN', 'OUTPUT', base.milled * 0.13, NULL, NULL, 'Milling day ' || d, 7),
  ('Yard', 'BRAN', 'OUTPUT', base.milled * 0.095, NULL, NULL, 'Milling day ' || d, 7),
  ('Yard', 'HUSK', 'OUTPUT', base.milled * 0.21, NULL, NULL, 'Milling day ' || d, 7),
  ('Godown A', 'RICE-HEAD', 'DISPATCH', -base.milled * base.hry * 0.92, NULL, 3850::numeric, 'Dispatch day ' || d, 9)
) x(loc, item, mv, qty, bags, rate, ref, h);

-- Production lots with mass balance (one lot has unaccounted loss)
INSERT INTO production_lot(id, tenant_id, plant_id, lot_no, kind, machine, variety, planned_mt, status, opened_at, closed_at)
SELECT ('f0000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid, 'd0000000-0000-4000-8000-000000000001','e0000000-0000-4000-8000-000000000001',
       'MILL-LT' || lpad(n::text, 2, '0'), 'MILLING', CASE WHEN n % 2 = 0 THEN 'Line 2' ELSE 'Line 1' END, 'BPT5204 Raw', 440,
       CASE WHEN n >= 11 THEN 'OPEN' ELSE 'CLOSED' END, now() - ((60 - n * 5) || ' days')::interval, CASE WHEN n >= 11 THEN NULL ELSE now() - ((56 - n * 5) || ' days')::interval END
FROM generate_series(1, 12) n;
INSERT INTO lot_output(tenant_id, lot_id, fraction, kg)
SELECT 'd0000000-0000-4000-8000-000000000001', ('f0000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid, f.fraction, f.kg
FROM generate_series(1, 12) n,
LATERAL (VALUES ('INPUT', 440000::numeric), ('HEAD_RICE', 440000 * (0.512 + 0.01 * sin(n))), ('BROKEN', 440000 * 0.13), ('REJECTION', 440000 * 0.015),
                ('BRAN', 440000 * 0.095), ('HUSK', CASE WHEN n = 10 THEN 440000 * 0.19 ELSE 440000 * (0.21 - 0.01 * sin(n)) END),
                ('MOISTURE_LOSS', 440000 * 0.035)) f(fraction, kg);

-- QC: two tests a day
INSERT INTO qc_test(tenant_id, lot_id, report_no, shift, results, verdict, tested_at)
SELECT 'd0000000-0000-4000-8000-000000000001', ('f0000000-0000-4000-8000-' || lpad((1 + (60 - d) / 5)::text, 12, '0'))::uuid,
       'QC' || lpad((d * 2 + s)::text, 4, '0'), CASE s WHEN 0 THEN 'Day' ELSE 'Night' END,
       jsonb_build_object('grainLengthMm', round((5.1 + 0.1 * sin(d))::numeric, 2), 'brokenPct', round((4.3 + 0.8 * sin(d * 1.7 + s))::numeric, 2),
                          'moisturePct', round((12.8 + 0.6 * cos(d))::numeric, 1), 'chalkyPct', round((2.5 + sin(d))::numeric, 1)),
       CASE WHEN 4.3 + 0.8 * sin(d * 1.7 + s) > 5 THEN 'FAIL' WHEN 4.3 + 0.8 * sin(d * 1.7 + s) > 4.6 THEN 'WATCH' ELSE 'PASS' END,
       now() - (d || ' days')::interval + s * interval '12 hours'
FROM generate_series(1, 60) d, generate_series(0, 1) s;

-- Energy: about 55 kWh per MT, ~62% solar
INSERT INTO energy_reading(tenant_id, plant_id, reading_date, solar_kwh, grid_kwh)
SELECT 'd0000000-0000-4000-8000-000000000001','e0000000-0000-4000-8000-000000000001', (now() - (d || ' days')::interval)::date,
       round(((88 + 9 * sin(d / 3.0)) * 55 * 0.62)::numeric, 2), round(((88 + 9 * sin(d / 3.0)) * (55 - 3 * cos(d / 7.0)) * 0.38)::numeric, 2)
FROM generate_series(1, 60) d;

-- CMR: one agreement at high risk (the review's example), one comfortable
INSERT INTO cmr_agreement(id, tenant_id, state_code, season, agency, rice_type, paddy_allotted_mt, outturn_pct, frk_rice_kg_per_kernel_kg, deadline, paddy_received_mt) VALUES
 ('c0000000-0000-4000-8000-000000000001', 'd0000000-0000-4000-8000-000000000001', '36', 'Kharif 2026-27', 'State Civil Supplies Corporation', 'BOILED', 5000, 68, 100, (now() + interval '6 days')::date, 4820),
 ('c0000000-0000-4000-8000-000000000002', 'd0000000-0000-4000-8000-000000000001', '36', 'Kharif 2026-27', 'State Civil Supplies Corporation', 'RAW', 6000, 67, 100, (now() + interval '75 days')::date, 5420);
INSERT INTO cmr_ack(tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, frk_kg, result, result_reason, delivered_on)
SELECT 'd0000000-0000-4000-8000-000000000001', a, 'ACK-' || a_no || '-' || lpad(n::text, 3, '0'), CASE WHEN n % 2 = 0 THEN 'Depot 1 · Nalgonda' ELSE 'Depot 2 · Miryalguda' END,
       'TS 05 UB ' || (1000 + n), 568, mt, mt * 10, CASE WHEN n = 7 THEN 'REJECTED' ELSE 'ACCEPTED' END, CASE WHEN n = 7 THEN 'Broken above 25% at depot' END, (now() - ((90 - n) || ' days')::interval)::date
FROM (VALUES ('c0000000-0000-4000-8000-000000000001'::uuid, 'P', 40, 71.0::numeric), ('c0000000-0000-4000-8000-000000000002'::uuid, 'R', 60, 40.0::numeric)) v(a, a_no, cnt, mt),
     LATERAL generate_series(1, cnt) n;

-- Today's gate: tokens at every stage, with the weighments their stage implies
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, driver_name, driver_phone, party_name, purchase_type, variety, bags, stage, moisture_pct, fm_pct, godown, reject_reason, opened_at, stage_at, cmr_agreement_id)
SELECT ('a0000000-0000-4000-8000-' || lpad(t.no::text, 12, '0'))::uuid, 'd0000000-0000-4000-8000-000000000001','e0000000-0000-4000-8000-000000000001',
       t.no, t.veh, t.drv, '98490' || lpad(t.no::text, 5, '0'), t.party, t.ptype, 'BPT5204', t.bags, t.stage, t.moist, t.fm, t.godown, t.rej,
       now() - t.mins * interval '1 minute' - interval '40 minutes', now() - t.mins * interval '1 minute',
       CASE WHEN t.ptype = 'CMR' THEN 'c0000000-0000-4000-8000-000000000002'::uuid END
FROM (VALUES
  (1101, 'TS 05 UB 2231', 'Srinu', 'Ramulu Goud', 'DIRECT', 560, 'GATE_ENTRY', NULL::numeric, NULL::numeric, NULL, NULL, 4),
  (1102, 'TS 29 T 4410', 'Mallesh', 'Sai Krishna Traders', 'BROKER', 640, 'QUALITY', NULL, NULL, NULL, NULL, 38),
  (1103, 'AP 24 TB 7720', 'Yadaiah', 'Venkat Reddy', 'DIRECT', 480, 'GROSS_WEIGHT', 17.6, 0.6, NULL, NULL, 9),
  (1104, 'TS 05 UC 8812', 'Raju', 'State Civil Supplies Corporation', 'CMR', 700, 'UNLOADING', 16.9, 0.5, NULL, NULL, 22),
  (1105, 'TS 08 UD 1190', 'Naresh', 'Laxmi Narayana', 'DIRECT', 520, 'BILLING', 18.1, 0.8, 'Silo 2', NULL, 6),
  (1106, 'TS 05 UB 9034', 'Ravi', 'Sai Krishna Traders', 'BROKER', 610, 'BILLING', 17.4, 0.7, 'Silo 1', NULL, 12),
  (1107, 'TS 12 TA 5521', 'Shankar', 'Kistaiah', 'DIRECT', 400, 'EXITED', 17.0, 0.4, 'Silo 1', NULL, 95),
  (1108, 'TS 05 UA 3307', 'Anjaiah', 'Mallaiah', 'DIRECT', 450, 'REJECTED', 22.6, 1.4, NULL, 'Moisture 22.6% above the 21% limit', 70)
) t(no, veh, drv, party, ptype, bags, stage, moist, fm, godown, rej, mins);
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, device_id, captured_at)
SELECT 'd0000000-0000-4000-8000-000000000001', ('a0000000-0000-4000-8000-' || lpad(w.no::text, 12, '0'))::uuid, w.kind, w.kg, true, 'WB-1', now() - interval '20 minutes'
FROM (VALUES (1104, 'GROSS', 33950), (1105, 'GROSS', 27100), (1106, 'GROSS', 30200), (1106, 'TARE', 10050), (1107, 'GROSS', 22400), (1107, 'TARE', 8900)) w(no, kind, kg);
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, reason, device_id, captured_at) VALUES
 ('d0000000-0000-4000-8000-000000000001', 'a0000000-0000-4000-8000-000000001105', 'TARE', 9610, false, true, 'Indicator display fault, reading taken from print-out', 'WB-1', now() - interval '6 minutes');
INSERT INTO purchase_bill(tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, hamali, net_payable, landed_cost_per_qtl, status, created_at)
VALUES ('d0000000-0000-4000-8000-000000000001', 'a0000000-0000-4000-8000-000000001107', 'PB-1107', 132.43, 2320, 307237.60, 2400, 307237.60, 2338.12, 'DUE', now() - interval '80 minutes');

-- A few audit entries through the real chain
SELECT set_config('app.tenant_id', 'd0000000-0000-4000-8000-000000000001', false);
SELECT audit_append('lab', 'gate.token.reject', 'Token 1108', NULL, NULL, 'Moisture 22.6% above the 21% limit');
SELECT audit_append('wb-operator', 'gate.weighment.manual', 'Token 1105', NULL, '9.61', 'Indicator display fault, reading taken from print-out');
SELECT audit_append('office', 'purchase.bill.generate', 'PB-1107', NULL, '307237.60', NULL);
SELECT set_config('app.tenant_id', '', false);

-- Other mill: a little data so isolation is visible
INSERT INTO gate_token(tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
VALUES ('d0000000-0000-4000-8000-000000000002','e0000000-0000-4000-8000-000000000002', 5001, 'TS 99 ZZ 0001', 'Other Farmer', 'DIRECT', 'QUALITY');
