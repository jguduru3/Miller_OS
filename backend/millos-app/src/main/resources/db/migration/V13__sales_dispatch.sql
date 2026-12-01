-- Sales and dispatch: orders with GST and credit control, dispatches that are tax invoices (append-only), stock and
-- order quantities that cannot be exceeded, rice that leaves only from QC-released lots, e-way bill above ₹50,000.

ALTER TABLE party ADD COLUMN state_code text CHECK (state_code IS NULL OR state_code ~ '^\d{2}$'), ADD COLUMN address text;
ALTER TABLE tenant ADD CONSTRAINT tenant_state_code CHECK (state_code IS NULL OR state_code ~ '^\d{2}$') NOT VALID;

CREATE TABLE sales_order (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  order_no text NOT NULL, customer_id uuid NOT NULL REFERENCES party(id), place_of_supply text NOT NULL CHECK (place_of_supply ~ '^\d{2}$'),
  status text NOT NULL CHECK (status IN ('QUOTATION','CONFIRMED','CLOSED','CANCELLED')),
  taxable numeric(14,2) NOT NULL, cgst numeric(14,2) NOT NULL, sgst numeric(14,2) NOT NULL, igst numeric(14,2) NOT NULL, total numeric(14,2) NOT NULL,
  credit_override_by text, credit_override_reason text, cancel_reason text,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), confirmed_at timestamptz, version bigint NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, order_no),
  FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id),
  CONSTRAINT sales_order_credit_maker_checker CHECK (credit_override_by IS NULL OR credit_override_by <> created_by),
  CONSTRAINT sales_order_cancel_reason CHECK (status <> 'CANCELLED' OR length(trim(coalesce(cancel_reason,''))) > 0)
);

CREATE TABLE sales_order_line (
  id bigserial, tenant_id uuid NOT NULL REFERENCES tenant(id), order_id uuid NOT NULL REFERENCES sales_order(id), line_no int NOT NULL,
  item text NOT NULL, qty_mt numeric(14,3) NOT NULL CHECK (qty_mt > 0), rate_per_qtl numeric(10,2) NOT NULL CHECK (rate_per_qtl > 0),
  gst_pct numeric(5,2) NOT NULL CHECK (gst_pct BETWEEN 0 AND 28), dispatched_mt numeric(14,3) NOT NULL DEFAULT 0,
  PRIMARY KEY (tenant_id, id), UNIQUE (tenant_id, order_id, line_no),
  CONSTRAINT sales_order_line_not_over CHECK (dispatched_mt >= 0 AND dispatched_mt <= qty_mt)
);

-- A dispatch is a tax invoice: numbered once per financial year, never edited.
CREATE TABLE dispatch (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  order_id uuid NOT NULL REFERENCES sales_order(id), invoice_no text NOT NULL CHECK (length(invoice_no) <= 16), invoice_date date NOT NULL,
  vehicle_no text NOT NULL CHECK (vehicle_no ~ '^([A-Z]{2} \d{1,2}( [A-Z]{1,3})? \d{1,4}|\d{2} BH \d{4} [A-Z]{1,2})$'),
  transporter text, distance_km int CHECK (distance_km IS NULL OR distance_km BETWEEN 1 AND 4000),
  eway_bill_no text CHECK (eway_bill_no IS NULL OR eway_bill_no ~ '^\d{12}$'), eway_valid_until timestamptz,
  irn text CHECK (irn IS NULL OR irn ~ '^[0-9a-f]{64}$'), compliance_mode text NOT NULL CHECK (compliance_mode IN ('MANUAL','TEST','LIVE')),
  taxable numeric(14,2) NOT NULL, cgst numeric(14,2) NOT NULL, sgst numeric(14,2) NOT NULL, igst numeric(14,2) NOT NULL, total numeric(14,2) NOT NULL,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, invoice_no),
  FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id),
  CONSTRAINT dispatch_eway_required CHECK (total <= 50000 OR eway_bill_no IS NOT NULL)
);
CREATE TRIGGER dispatch_append_only BEFORE UPDATE OR DELETE ON dispatch FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

CREATE TABLE dispatch_line (
  id bigserial, tenant_id uuid NOT NULL REFERENCES tenant(id), dispatch_id uuid NOT NULL REFERENCES dispatch(id),
  order_line_id bigint NOT NULL, location text NOT NULL, item text NOT NULL, lot_id uuid REFERENCES production_lot(id),
  qty_mt numeric(14,3) NOT NULL CHECK (qty_mt > 0),
  PRIMARY KEY (tenant_id, id), FOREIGN KEY (tenant_id, order_line_id) REFERENCES sales_order_line (tenant_id, id)
);
CREATE TRIGGER dispatch_line_append_only BEFORE UPDATE OR DELETE ON dispatch_line FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- Rice leaves only from a lot QC has released (same rule as Dispatching.requireQc); the order line can never be
-- dispatched beyond what was ordered (CHECK on sales_order_line, applied here).
CREATE OR REPLACE FUNCTION dispatch_line_apply() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF upper(NEW.item) LIKE 'RICE-%' OR upper(NEW.item) LIKE 'CUSTODY-RICE-%' THEN
    IF NEW.lot_id IS NULL THEN RAISE EXCEPTION 'rice dispatched without a lot' USING ERRCODE = 'check_violation'; END IF;
    IF qc_lot_state(NEW.lot_id) NOT IN ('RELEASED','RELEASED_UNDER_CONCESSION') THEN
      RAISE EXCEPTION 'lot not released by QC' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  UPDATE sales_order_line SET dispatched_mt = dispatched_mt + NEW.qty_mt WHERE tenant_id = NEW.tenant_id AND id = NEW.order_line_id;
  RETURN NEW;
END $$;
CREATE TRIGGER dispatch_line_apply BEFORE INSERT ON dispatch_line FOR EACH ROW EXECUTE FUNCTION dispatch_line_apply();

-- What each customer owes: invoices raised. Receipts are subtracted once Accounts records them.
CREATE VIEW customer_invoiced WITH (security_invoker = true) AS
  SELECT d.tenant_id, o.customer_id, sum(d.total) AS invoiced, max(d.invoice_date) AS last_invoice
  FROM dispatch d JOIN sales_order o ON o.id = d.order_id GROUP BY d.tenant_id, o.customer_id;

SELECT apply_tenant_rls();
