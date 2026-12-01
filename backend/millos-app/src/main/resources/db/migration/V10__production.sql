-- Production: lots with an append-only movement journal (inputs, outputs, approved reversals), lot totals maintained
-- by the database from that journal, mass balance on close, and stock that can never go negative.

ALTER TABLE production_lot
  ADD COLUMN version bigint NOT NULL DEFAULT 0,
  ADD COLUMN custody boolean,
  ADD COLUMN opened_by text,
  ADD COLUMN closed_by text,
  ADD COLUMN close_reason text,
  ADD COLUMN close_result jsonb;

-- Every quantity that moves into or out of a lot. Facts are never edited: a wrong entry is corrected by a REVERSAL
-- (approver + reason), which the totals below subtract.
CREATE TABLE lot_movement (
  id bigserial, tenant_id uuid NOT NULL REFERENCES tenant(id), lot_id uuid NOT NULL REFERENCES production_lot(id),
  kind text NOT NULL CHECK (kind IN ('INPUT','OUTPUT','REVERSAL')),
  fraction text CHECK (fraction IN ('INPUT','HEAD_RICE','BROKEN','REJECTION','BRAN','HUSK','MOISTURE_LOSS','OTHER')),
  kg numeric(14,3) NOT NULL CHECK (kg > 0),
  location text, item text, source_lot_id uuid REFERENCES production_lot(id),
  actor text NOT NULL, reason text, occurred_at timestamptz NOT NULL DEFAULT now(),
  reverses_id bigint,   -- the INPUT or OUTPUT entry a REVERSAL undoes (in full, at most once)
  PRIMARY KEY (tenant_id, id),
  FOREIGN KEY (tenant_id, reverses_id) REFERENCES lot_movement (tenant_id, id),
  CONSTRAINT lot_movement_shape CHECK (
    (kind = 'INPUT' AND fraction IS NULL AND location IS NOT NULL AND item IS NOT NULL) OR
    (kind = 'OUTPUT' AND fraction IS NOT NULL AND fraction <> 'INPUT') OR
    (kind = 'REVERSAL' AND fraction IS NOT NULL AND length(trim(coalesce(reason,''))) > 0))
);
CREATE UNIQUE INDEX lot_movement_reversed_once ON lot_movement (tenant_id, reverses_id) WHERE reverses_id IS NOT NULL;
CREATE INDEX lot_movement_lot ON lot_movement (tenant_id, lot_id, id);
CREATE TRIGGER lot_movement_append_only BEFORE UPDATE OR DELETE ON lot_movement FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- A closed lot takes no movements.
CREATE OR REPLACE FUNCTION lot_movement_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF (SELECT status FROM production_lot WHERE id = NEW.lot_id) <> 'OPEN' THEN
    RAISE EXCEPTION 'lot is closed' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER lot_movement_guard BEFORE INSERT ON lot_movement FOR EACH ROW EXECUTE FUNCTION lot_movement_guard();

-- Lot totals (lot_output, fraction 'INPUT' = material issued in) follow the journal, and outputs never exceed input.
CREATE OR REPLACE FUNCTION lot_movement_apply() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE k text := CASE NEW.kind WHEN 'INPUT' THEN 'INPUT' ELSE NEW.fraction END;
        delta numeric := CASE NEW.kind WHEN 'REVERSAL' THEN -NEW.kg ELSE NEW.kg END;
        inp numeric; outp numeric;
BEGIN
  IF delta > 0 THEN
    INSERT INTO lot_output(tenant_id, lot_id, fraction, kg) VALUES (NEW.tenant_id, NEW.lot_id, k, delta)
      ON CONFLICT (tenant_id, lot_id, fraction) DO UPDATE SET kg = lot_output.kg + EXCLUDED.kg, recorded_at = now();
  ELSE
    -- A reversal subtracts from an existing total; the CHECK (kg >= 0) on lot_output refuses going below zero.
    UPDATE lot_output SET kg = kg + delta, recorded_at = now() WHERE tenant_id = NEW.tenant_id AND lot_id = NEW.lot_id AND fraction = k;
    IF NOT FOUND THEN RAISE EXCEPTION 'nothing recorded to reverse for %', k USING ERRCODE = 'check_violation'; END IF;
  END IF;
  SELECT coalesce(sum(kg) FILTER (WHERE fraction = 'INPUT'), 0), coalesce(sum(kg) FILTER (WHERE fraction <> 'INPUT'), 0)
    INTO inp, outp FROM lot_output WHERE tenant_id = NEW.tenant_id AND lot_id = NEW.lot_id;
  IF outp > inp THEN
    RAISE EXCEPTION 'lot outputs exceed input' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER lot_movement_apply AFTER INSERT ON lot_movement FOR EACH ROW EXECUTE FUNCTION lot_movement_apply();

-- Stock never goes negative at a location for an item. Serialised per (plant, location, item) so two desks issuing
-- at once cannot both take the last tonne. Applies to the application roles; migrations and seeds load history freely.
CREATE OR REPLACE FUNCTION stock_never_negative() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE bal numeric;
BEGIN
  IF NEW.qty_mt >= 0 OR current_user NOT IN ('millos_app', 'millos_platform') THEN RETURN NEW; END IF;
  PERFORM pg_advisory_xact_lock(hashtextextended('stock:' || NEW.tenant_id || ':' || NEW.plant_id || ':' || NEW.location || ':' || NEW.item, 0));
  SELECT coalesce(sum(qty_mt), 0) INTO bal FROM stock_ledger
    WHERE tenant_id = NEW.tenant_id AND plant_id = NEW.plant_id AND location = NEW.location AND item = NEW.item;
  IF bal + NEW.qty_mt < 0 THEN
    RAISE EXCEPTION 'not enough stock: % MT of % at %, % requested', bal, NEW.item, NEW.location, -NEW.qty_mt USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER stock_never_negative BEFORE INSERT ON stock_ledger FOR EACH ROW EXECUTE FUNCTION stock_never_negative();

-- Lot genealogy links must stay within one mill's lots or references (already tenant-scoped by RLS); add an index for tracing.
CREATE INDEX lot_link_child ON lot_link (tenant_id, child_ref);

SELECT apply_tenant_rls();
