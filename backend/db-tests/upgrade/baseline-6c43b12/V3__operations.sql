-- Mill operations: plants, parties, gate tokens, weighments, purchase bills, stock ledger, lots, QC, CMR.
CREATE TABLE plant (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), code text NOT NULL, name text NOT NULL,
  capacity_mt_per_day numeric(10,2), UNIQUE (tenant_id, code));
CREATE TABLE device (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  kind text NOT NULL CHECK (kind IN ('EDGE_GATEWAY','WEIGHBRIDGE','CAMERA','PRINTER','LABEL_PRINTER','TABLET')), code text NOT NULL,
  last_seen_at timestamptz, UNIQUE (tenant_id, code));
CREATE TABLE party (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id),
  kind text NOT NULL CHECK (kind IN ('FARMER','BROKER','TRADER','CUSTOMER','AGENCY','TRANSPORTER','SUPPLIER')), name text NOT NULL, gstin text, phone text,
  credit_limit_inr numeric(14,2), created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX party_name_trgm ON party USING gin (name gin_trgm_ops);

CREATE TABLE gate_token (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  token_no int NOT NULL, vehicle_no text NOT NULL, temp_vehicle boolean NOT NULL DEFAULT false, driver_name text, driver_phone text,
  party_id uuid REFERENCES party(id), party_name text NOT NULL, broker_id uuid REFERENCES party(id),
  purchase_type text NOT NULL CHECK (purchase_type IN ('DIRECT','BROKER','CMR','JOB_WORK')), variety text, bags int,
  stage text NOT NULL CHECK (stage IN ('GATE_ENTRY','QUALITY','GROSS_WEIGHT','UNLOADING','TARE_WEIGHT','BILLING','GATE_PASS','EXITED','REJECTED')),
  moisture_pct numeric(5,2), fm_pct numeric(5,2), godown text, stack text, reject_reason text,
  version bigint NOT NULL DEFAULT 0, opened_at timestamptz NOT NULL DEFAULT now(), stage_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, plant_id, token_no),
  CHECK (stage <> 'REJECTED' OR length(trim(coalesce(reject_reason,''))) > 0)
);
CREATE INDEX gate_token_open ON gate_token (tenant_id, plant_id, stage) WHERE stage NOT IN ('EXITED','REJECTED');

CREATE TABLE gate_event (
  tenant_id uuid NOT NULL, token_id uuid NOT NULL, event_type text NOT NULL, actor text NOT NULL, detail text,
  occurred_at timestamptz NOT NULL DEFAULT now(), id bigserial, PRIMARY KEY (tenant_id, occurred_at, id)
) PARTITION BY RANGE (occurred_at);
CREATE TABLE gate_event_default PARTITION OF gate_event DEFAULT;

CREATE TABLE weighment (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), token_id uuid NOT NULL REFERENCES gate_token(id),
  kind text NOT NULL CHECK (kind IN ('GROSS','TARE','DISPATCH_GROSS','DISPATCH_TARE')), kg bigint NOT NULL CHECK (kg > 0),
  stable boolean NOT NULL, manual boolean NOT NULL DEFAULT false, reason text, device_id text NOT NULL, photo_uri text,
  idempotency_key text, captured_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT weighment_integrity CHECK ((manual AND length(trim(coalesce(reason,''))) > 0) OR (NOT manual AND stable)),
  UNIQUE (tenant_id, idempotency_key)
);
CREATE INDEX weighment_token ON weighment (tenant_id, token_id);

CREATE TABLE purchase_bill (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), token_id uuid NOT NULL UNIQUE REFERENCES gate_token(id),
  bill_no text NOT NULL, payable_qtl numeric(12,2) NOT NULL, rate_per_qtl numeric(10,2) NOT NULL, paddy_value numeric(14,2) NOT NULL,
  advance_adjusted numeric(14,2) NOT NULL DEFAULT 0, hamali numeric(12,2) NOT NULL DEFAULT 0, broker_commission numeric(12,2) NOT NULL DEFAULT 0,
  net_payable numeric(14,2) NOT NULL, landed_cost_per_qtl numeric(10,2), status text NOT NULL DEFAULT 'DUE' CHECK (status IN ('DUE','PAID','CANCELLED')),
  created_at timestamptz NOT NULL DEFAULT now(), UNIQUE (tenant_id, bill_no)
);

CREATE TABLE stock_ledger (
  tenant_id uuid NOT NULL, plant_id uuid NOT NULL, location text NOT NULL, stack text, item text NOT NULL, lot_ref text,
  movement text NOT NULL CHECK (movement IN ('OPENING','RECEIPT','ISSUE','CONSUMPTION','OUTPUT','DISPATCH','TRANSFER_IN','TRANSFER_OUT','ADJUSTMENT')),
  qty_mt numeric(14,3) NOT NULL, bags int, rate_per_qtl numeric(10,2), reference text NOT NULL, occurred_at timestamptz NOT NULL DEFAULT now(), id bigserial,
  PRIMARY KEY (tenant_id, occurred_at, id),
  CONSTRAINT stock_sign CHECK (
    (movement IN ('OPENING','RECEIPT','OUTPUT','TRANSFER_IN') AND qty_mt > 0) OR
    (movement IN ('ISSUE','CONSUMPTION','DISPATCH','TRANSFER_OUT') AND qty_mt < 0) OR
    (movement = 'ADJUSTMENT' AND qty_mt <> 0))
) PARTITION BY RANGE (occurred_at);
CREATE TABLE stock_ledger_default PARTITION OF stock_ledger DEFAULT;
CREATE INDEX stock_ledger_item ON stock_ledger (tenant_id, plant_id, location, item);

CREATE VIEW stock_balance WITH (security_invoker = true) AS
  SELECT tenant_id, plant_id, location, item, sum(qty_mt) AS qty_mt, sum(coalesce(bags,0)) AS bags, max(occurred_at) AS last_movement_at
  FROM stock_ledger GROUP BY tenant_id, plant_id, location, item;

CREATE TABLE production_lot (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  lot_no text NOT NULL, kind text NOT NULL CHECK (kind IN ('PARBOIL','MILLING','SORTEX','PACKING')), machine text, variety text,
  planned_mt numeric(12,3), status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED')), opened_at timestamptz NOT NULL DEFAULT now(), closed_at timestamptz,
  UNIQUE (tenant_id, lot_no)
);
CREATE TABLE lot_output (tenant_id uuid NOT NULL REFERENCES tenant(id), lot_id uuid NOT NULL REFERENCES production_lot(id), fraction text NOT NULL, kg numeric(14,3) NOT NULL CHECK (kg >= 0),
  recorded_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY (tenant_id, lot_id, fraction));
CREATE TABLE lot_link (tenant_id uuid NOT NULL REFERENCES tenant(id), parent_ref text NOT NULL, child_ref text NOT NULL, qty_mt numeric(14,3),
  linked_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY (tenant_id, parent_ref, child_ref), CHECK (parent_ref <> child_ref));
CREATE TABLE qc_test (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), lot_id uuid REFERENCES production_lot(id),
  report_no text NOT NULL, shift text, results jsonb NOT NULL, verdict text NOT NULL CHECK (verdict IN ('PASS','WATCH','FAIL')),
  tested_at timestamptz NOT NULL DEFAULT now(), UNIQUE (tenant_id, report_no));

CREATE TABLE cmr_agreement (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), state_code text NOT NULL,
  season text NOT NULL, agency text NOT NULL, rice_type text NOT NULL, paddy_allotted_mt numeric(12,3) NOT NULL, outturn_pct numeric(5,2) NOT NULL,
  frk_rice_kg_per_kernel_kg numeric(8,2), deadline date NOT NULL, rules jsonb NOT NULL DEFAULT '{}'::jsonb);
CREATE TABLE cmr_ack (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), agreement_id uuid NOT NULL REFERENCES cmr_agreement(id),
  ack_no text NOT NULL, depot text NOT NULL, lorry_no text NOT NULL, bags int NOT NULL, rice_mt numeric(10,3) NOT NULL CHECK (rice_mt > 0), frk_kg numeric(10,3),
  result text NOT NULL DEFAULT 'PENDING' CHECK (result IN ('PENDING','ACCEPTED','REJECTED','REDELIVERED')), delivered_on date NOT NULL, UNIQUE (tenant_id, ack_no));

CREATE TRIGGER weighment_append_only BEFORE UPDATE OR DELETE ON weighment FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
CREATE TRIGGER gate_event_append_only BEFORE UPDATE OR DELETE ON gate_event FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
CREATE TRIGGER stock_ledger_append_only BEFORE UPDATE OR DELETE ON stock_ledger FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
SELECT apply_tenant_rls();
