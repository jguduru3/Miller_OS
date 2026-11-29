-- Sales and dispatch: QC release, never over the order, e-way bill above ₹50,000, real vehicle numbers,
-- invoices unique and never edited, credit maker-checker, isolation.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status, state_code) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE','03'),
                                                               ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE','03');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

INSERT INTO party(id, tenant_id, kind, name, state_code, credit_limit_inr) VALUES ('c0000000-0000-0000-0000-00000000000c', current_tenant(), 'CUSTOMER', 'Gulf Star', '27', 1000000);
INSERT INTO production_lot(id, tenant_id, plant_id, lot_no, kind, status) VALUES ('f0000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','SRTX-U1-0001','SORTEX','CLOSED');
INSERT INTO sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('50000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','SO-U1-00001','c0000000-0000-0000-0000-00000000000c','27','CONFIRMED',450000,0,0,22500,472500,'sales');
INSERT INTO sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct)
  VALUES (1, current_tenant(),'50000000-0000-0000-0000-000000000001',1,'RICE-HEAD-1121',10,4500,5),
         (2, current_tenant(),'50000000-0000-0000-0000-000000000001',2,'BRAN',2,1800,5);

-- The salesperson cannot approve the credit on their own order.
DO $$ BEGIN
  UPDATE sales_order SET credit_override_by = 'sales', credit_override_reason = 'regular buyer pays in time' WHERE order_no = 'SO-U1-00001';
  RAISE EXCEPTION 'ASSERTION FAILED: self-approved credit';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- A fake vehicle number and a missing e-way bill above ₹50,000 are refused.
DO $$ BEGIN
  INSERT INTO dispatch(tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000001','U1/26-27/00001',current_date,'tgfhg','MANUAL',1000,0,0,50,1050,'store');
  RAISE EXCEPTION 'ASSERTION FAILED: fake vehicle accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO dispatch(tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000001','U1/26-27/00001',current_date,'PB 10 AB 4521','MANUAL',90000,0,0,4500,94500,'store');
  RAISE EXCEPTION 'ASSERTION FAILED: dispatch above 50,000 without e-way bill';
EXCEPTION WHEN check_violation THEN NULL; END $$;

INSERT INTO dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, eway_bill_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('d1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000001',
          'U1/26-27/00001',current_date,'PB 10 AB 4521','331009876543','MANUAL',225000,0,0,11250,236250,'store');

-- Rice from an untested or held lot is refused; once QC passes it goes.
DO $$ BEGIN
  INSERT INTO dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, lot_id, qty_mt)
    VALUES (current_tenant(),'d1000000-0000-0000-0000-000000000001',1,'Godown A','RICE-HEAD-1121','f0000000-0000-0000-0000-000000000001',5);
  RAISE EXCEPTION 'ASSERTION FAILED: untested lot dispatched';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, qty_mt)
    VALUES (current_tenant(),'d1000000-0000-0000-0000-000000000001',1,'Godown A','RICE-HEAD-1121',5);
  RAISE EXCEPTION 'ASSERTION FAILED: rice without a lot dispatched';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO qc_test(tenant_id, lot_id, report_no, results, verdict, tested_by) VALUES (current_tenant(),'f0000000-0000-0000-0000-000000000001','QC-U1-00001','{"brokenPct":3.9}','PASS','lab');
INSERT INTO dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, lot_id, qty_mt)
  VALUES (current_tenant(),'d1000000-0000-0000-0000-000000000001',1,'Godown A','RICE-HEAD-1121','f0000000-0000-0000-0000-000000000001',5);
SELECT pg_temp.check((SELECT dispatched_mt FROM sales_order_line WHERE id = 1) = 5, 'order line shows 5 MT dispatched');

-- Never beyond the order: 5 MT left on the line, 5.001 refused.
DO $$ BEGIN
  INSERT INTO dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, lot_id, qty_mt)
    VALUES (current_tenant(),'d1000000-0000-0000-0000-000000000001',1,'Godown A','RICE-HEAD-1121','f0000000-0000-0000-0000-000000000001',5.001);
  RAISE EXCEPTION 'ASSERTION FAILED: dispatched beyond the order';
EXCEPTION WHEN check_violation THEN NULL; END $$;
-- By-products need no lot.
INSERT INTO dispatch_line(tenant_id, dispatch_id, order_line_id, location, item, qty_mt) VALUES (current_tenant(),'d1000000-0000-0000-0000-000000000001',2,'Yard','BRAN',2);

-- Invoices are never edited, deleted or reused.
DO $$ BEGIN
  UPDATE dispatch SET total = 1;
  RAISE EXCEPTION 'ASSERTION FAILED: invoice edited';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  INSERT INTO dispatch(tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000001','U1/26-27/00001',current_date,'PB 10 AB 4522','MANUAL',100,0,0,5,105,'store');
  RAISE EXCEPTION 'ASSERTION FAILED: invoice number reused';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
SELECT pg_temp.check((SELECT invoiced FROM customer_invoiced) = 236250, 'customer owes the invoice total');

-- Another mill sees no orders, invoices or customers.
SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM sales_order) + (SELECT count(*) FROM dispatch) + (SELECT count(*) FROM party) = 0, 'mill B sees nothing');

RESET ROLE;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
  WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0, 'every tenant table forces RLS');
