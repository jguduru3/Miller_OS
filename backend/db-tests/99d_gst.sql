-- GST filing: one record per month and return, never changed; once GSTR-1 is filed for a month, no invoice dated in it.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status, gstin) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE','36AABCV1234F1Z7'),
                                                          ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE',NULL);
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
INSERT INTO party(id, tenant_id, kind, name, state_code) VALUES ('bbbbbbbb-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','CUSTOMER','Shop','36');
INSERT INTO sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('cccccccc-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','SO-1','bbbbbbbb-0000-0000-0000-000000000001','36','CONFIRMED',100,2.5,2.5,0,105,'s');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO gst_return_filing(tenant_id, period, return_type, arn, filed_on, filed_by, invoices, taxable, tax) VALUES (current_tenant(),'2026-10','GSTR1','AA3610260123456', date '2026-11-11','acct',1,100,5);
DO $$ BEGIN
  INSERT INTO gst_return_filing(tenant_id, period, return_type, arn, filed_on, filed_by, invoices, taxable, tax) VALUES (current_tenant(),'2026-10','GSTR1','AA3610260999999', date '2026-11-12','acct',1,100,5);
  RAISE EXCEPTION 'ASSERTION FAILED: filed twice';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE gst_return_filing SET arn = 'AA3610260000000';
  RAISE EXCEPTION 'ASSERTION FAILED: filing changed';
EXCEPTION WHEN others THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  INSERT INTO dispatch(tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','cccccccc-0000-0000-0000-000000000001','U1/26-27/00099', date '2026-10-31','TS 05 UB 1234','MANUAL',100,2.5,2.5,0,105,'s');
  RAISE EXCEPTION 'ASSERTION FAILED: invoice dated into a filed month';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO dispatch(tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
  VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','cccccccc-0000-0000-0000-000000000001','U1/26-27/00100', date '2026-11-02','TS 05 UB 1234','MANUAL',100,2.5,2.5,0,105,'s');
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM gst_return_filing) = 0, 'mill B sees nothing');
RESET ROLE;
