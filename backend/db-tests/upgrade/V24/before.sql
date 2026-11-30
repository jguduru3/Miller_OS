-- Invoices and receipts as they stand before V24: one part-paid invoice.
INSERT INTO tenant(id, code, name, status, state_code) VALUES ('11111111-1111-1111-1111-111111111111','LIVEA','Live Mill','ACTIVE','36');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
INSERT INTO party(id, tenant_id, kind, name, state_code) VALUES ('bbbbbbbb-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','CUSTOMER','Shop','36');
INSERT INTO sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('cccccccc-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','SO-1','bbbbbbbb-0000-0000-0000-000000000001','36','CONFIRMED',40000,1000,1000,0,42000,'s');
INSERT INTO sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct) VALUES (1,'11111111-1111-1111-1111-111111111111','cccccccc-0000-0000-0000-000000000001',1,'BRAN',20,200,5);
INSERT INTO dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('dddddddd-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','cccccccc-0000-0000-0000-000000000001','U1/26-27/00001', current_date,'TS 05 UB 1234','MANUAL',40000,1000,1000,0,42000,'s');
INSERT INTO receipt(id, tenant_id, plant_id, receipt_no, party_id, amount, mode, reference, received_on, created_by)
  VALUES ('eeeeeeee-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','RC-1','bbbbbbbb-0000-0000-0000-000000000001',30000,'UPI','412345678901',current_date,'acct');
INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES ('11111111-1111-1111-1111-111111111111','eeeeeeee-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001',30000);
