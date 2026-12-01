-- CMR end to end: agreements managed in MillOS, CMR trucks tied to their agreement, paddy received computed from the
-- weighbridge (not a hand-kept counter), deliveries to the depot with FRK, and the depot's result recorded once.

ALTER TABLE cmr_agreement
  ADD COLUMN status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED')),
  ADD COLUMN frk_tolerance_pct numeric(5,2) NOT NULL DEFAULT 5 CHECK (frk_tolerance_pct BETWEEN 0 AND 20),
  ADD COLUMN created_by text, ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
  ADD COLUMN closed_by text, ADD COLUMN closed_at timestamptz, ADD COLUMN close_reason text;
-- Existing agreements written as 'Raw' / 'Parboiled' are normalised before the rule applies.
UPDATE cmr_agreement SET rice_type = CASE WHEN upper(rice_type) IN ('PARBOILED','BOILED','PB') THEN 'BOILED' WHEN upper(rice_type) = 'RAW' THEN 'RAW' ELSE rice_type END;
ALTER TABLE cmr_agreement ADD CONSTRAINT cmr_agreement_shape CHECK (rice_type IN ('RAW','BOILED') AND paddy_allotted_mt > 0 AND outturn_pct BETWEEN 50 AND 75) NOT VALID;
COMMENT ON COLUMN cmr_agreement.paddy_received_mt IS 'Paddy received before MillOS was used (opening balance); later receipts are computed from CMR gate tokens';

-- A CMR truck carries its agreement; nothing else does. CMR trucks already in the system when this arrives are marked
-- legacy, so the ones still in the yard can finish their weighing.
ALTER TABLE gate_token ADD COLUMN cmr_agreement_id uuid REFERENCES cmr_agreement(id), ADD COLUMN cmr_legacy boolean NOT NULL DEFAULT false;
UPDATE gate_token SET cmr_legacy = true WHERE purchase_type = 'CMR';
ALTER TABLE gate_token ADD CONSTRAINT gate_token_cmr_agreement
  CHECK ((cmr_agreement_id IS NULL OR purchase_type = 'CMR') AND (purchase_type <> 'CMR' OR cmr_agreement_id IS NOT NULL OR cmr_legacy));
CREATE INDEX gate_token_cmr ON gate_token (cmr_agreement_id) WHERE cmr_agreement_id IS NOT NULL;

-- Paddy received on each agreement: opening balance plus the net weight of its trucks weighed out (not rejected or cancelled).
CREATE VIEW cmr_received WITH (security_invoker = true) AS
  SELECT a.tenant_id, a.id AS agreement_id,
         a.paddy_received_mt + coalesce((
           SELECT sum(g.kg - t.kg) / 1000.0 FROM gate_token k
           JOIN weighment g ON g.token_id = k.id AND g.kind = 'GROSS' JOIN weighment t ON t.token_id = k.id AND t.kind = 'TARE'
           WHERE k.cmr_agreement_id = a.id AND k.stage NOT IN ('REJECTED','CANCELLED')), 0) AS received_mt
  FROM cmr_agreement a;

-- Deliveries: where the rice came from, the lot (QC), FRK, who sent it, and the depot's result once.
ALTER TABLE cmr_ack
  ADD COLUMN plant_id uuid, ADD COLUMN location text, ADD COLUMN item text, ADD COLUMN lot_id uuid REFERENCES production_lot(id),
  ADD COLUMN frk_location text, ADD COLUMN created_by text, ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
  ADD COLUMN result_by text, ADD COLUMN result_at timestamptz, ADD COLUMN result_reason text,
  ADD COLUMN redelivery_of uuid REFERENCES cmr_ack(id);
CREATE UNIQUE INDEX cmr_ack_redelivered_once ON cmr_ack (redelivery_of) WHERE redelivery_of IS NOT NULL;
UPDATE cmr_ack SET result_reason = 'Recorded before MillOS kept depot reasons' WHERE result = 'REJECTED' AND result_reason IS NULL;
ALTER TABLE cmr_ack ADD CONSTRAINT cmr_ack_reject_reason CHECK (result <> 'REJECTED' OR length(trim(coalesce(result_reason,''))) >= 5);

-- Only the result changes, and only once (PENDING to ACCEPTED or REJECTED); a note is never deleted.
CREATE OR REPLACE FUNCTION cmr_ack_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'a CMR acknowledgement is never deleted' USING ERRCODE = 'check_violation'; END IF;
  IF OLD.result <> 'PENDING' OR NEW.result NOT IN ('ACCEPTED','REJECTED')
     OR (NEW.ack_no, NEW.agreement_id, NEW.rice_mt, NEW.frk_kg, NEW.bags, NEW.lorry_no, NEW.depot, NEW.delivered_on, NEW.lot_id, NEW.redelivery_of)
        IS DISTINCT FROM (OLD.ack_no, OLD.agreement_id, OLD.rice_mt, OLD.frk_kg, OLD.bags, OLD.lorry_no, OLD.depot, OLD.delivered_on, OLD.lot_id, OLD.redelivery_of) THEN
    RAISE EXCEPTION 'the depot result is recorded once and the note never edited' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER cmr_ack_guard BEFORE UPDATE OR DELETE ON cmr_ack FOR EACH ROW EXECUTE FUNCTION cmr_ack_guard();

-- Rice for the depot leaves only from a lot QC has released (same rule as sales).
CREATE OR REPLACE FUNCTION cmr_ack_qc() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.lot_id IS NOT NULL AND qc_lot_state(NEW.lot_id) NOT IN ('RELEASED','RELEASED_UNDER_CONCESSION') THEN
    RAISE EXCEPTION 'lot not released by QC' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER cmr_ack_qc BEFORE INSERT ON cmr_ack FOR EACH ROW EXECUTE FUNCTION cmr_ack_qc();

SELECT apply_tenant_rls();
