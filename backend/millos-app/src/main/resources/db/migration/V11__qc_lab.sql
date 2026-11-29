-- QC lab: specifications, computed verdicts with the spec snapshot they were judged against, immutable results
-- (corrections are re-tests), and a QC hold on failed lots that only a re-test or an approver's concession lifts.

CREATE TABLE qc_spec (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id),
  code text NOT NULL, name text NOT NULL, variety text, buyer text,
  limits jsonb NOT NULL CHECK (jsonb_typeof(limits) = 'array' AND jsonb_array_length(limits) > 0),
  active boolean NOT NULL DEFAULT true, version int NOT NULL DEFAULT 1,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, code)
);

ALTER TABLE qc_test
  ADD COLUMN plant_id uuid,
  ADD COLUMN spec_id uuid REFERENCES qc_spec(id),
  ADD COLUMN spec_snapshot jsonb,
  ADD COLUMN breaches jsonb,
  ADD COLUMN tested_by text,
  ADD COLUMN retest_of uuid REFERENCES qc_test(id),
  ADD COLUMN sample_ref text;
ALTER TABLE qc_test ADD CONSTRAINT qc_test_plant_same_tenant FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id);
CREATE INDEX qc_test_lot_latest ON qc_test (tenant_id, lot_id, tested_at DESC);
-- A lab result is a fact. A wrong result is corrected by a re-test that points at it, never by editing.
CREATE TRIGGER qc_test_append_only BEFORE UPDATE OR DELETE ON qc_test FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- Release of a failed lot under concession: who, why, against which failed test. Facts, never edited.
CREATE TABLE qc_release (
  id bigserial, tenant_id uuid NOT NULL REFERENCES tenant(id), lot_id uuid NOT NULL REFERENCES production_lot(id),
  test_id uuid NOT NULL REFERENCES qc_test(id), released_by text NOT NULL,
  reason text NOT NULL CHECK (length(trim(reason)) >= 10), created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, id), UNIQUE (tenant_id, test_id)
);
CREATE TRIGGER qc_release_append_only BEFORE UPDATE OR DELETE ON qc_release FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- NOT_TESTED, RELEASED, HELD or RELEASED_UNDER_CONCESSION, from the lot's latest test (same rule as LotQcStatus).
CREATE OR REPLACE FUNCTION qc_lot_state(p_lot uuid) RETURNS text LANGUAGE sql STABLE AS $$
  SELECT CASE
    WHEN t.id IS NULL THEN 'NOT_TESTED'
    WHEN t.verdict <> 'FAIL' THEN 'RELEASED'
    WHEN EXISTS (SELECT 1 FROM qc_release r WHERE r.tenant_id = t.tenant_id AND r.test_id = t.id) THEN 'RELEASED_UNDER_CONCESSION'
    ELSE 'HELD' END
  FROM (SELECT NULL) x
  LEFT JOIN LATERAL (SELECT id, tenant_id, verdict FROM qc_test WHERE lot_id = p_lot ORDER BY tested_at DESC, id DESC LIMIT 1) t ON true
$$;

-- A lot on QC hold cannot feed the next step (sortex rice into packing, and later dispatch). Closed lots stay frozen.
CREATE OR REPLACE FUNCTION lot_movement_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF (SELECT status FROM production_lot WHERE id = NEW.lot_id) <> 'OPEN' THEN
    RAISE EXCEPTION 'lot is closed' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'INPUT' AND NEW.source_lot_id IS NOT NULL AND qc_lot_state(NEW.source_lot_id) = 'HELD' THEN
    RAISE EXCEPTION 'source lot is on QC hold' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

SELECT apply_tenant_rls();
