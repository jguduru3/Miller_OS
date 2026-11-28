-- Offline sync is idempotent; book stock is derived from the append-only ledger.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

SELECT pg_temp.check(sync_claim('dev-wb-1:42','token-1025') = true, 'first delivery is claimed');
SELECT pg_temp.check(sync_claim('dev-wb-1:42','token-1025') = false, 'replay is detected');

INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference) VALUES
 ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','OPENING',1000,'opening'),
 ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','RECEIPT',300,'Token 1017'),
 ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','CONSUMPTION',-250,'MILL-LT18'),
 ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','ADJUSTMENT',-2,'PV-11');
SELECT pg_temp.check((SELECT qty_mt FROM stock_balance WHERE location='Silo 1' AND item='PADDY-1121') = 1048, 'book stock = ledger sum');

-- a receipt must be positive and a consumption negative
DO $$ BEGIN
  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, reference)
    VALUES ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','Silo 1','PADDY-1121','RECEIPT',-5,'bad');
  RAISE EXCEPTION 'ASSERTION FAILED: negative receipt accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- every write produced an outbox event for the AI/analytics stream
SELECT pg_temp.check((SELECT count(*) FROM outbox_event WHERE event_type='stock.moved') = 4, 'stock movements emit outbox events');
