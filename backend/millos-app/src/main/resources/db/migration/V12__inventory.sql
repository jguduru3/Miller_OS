-- Inventory: location master with capacity, physical counts that correct the book (small variances post at once,
-- larger ones wait for the owner or mill manager), and minimum stock levels.

CREATE TABLE stock_location (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  code text NOT NULL, kind text NOT NULL CHECK (kind IN ('SILO','GODOWN','YARD','BIN','OTHER')),
  capacity_mt numeric(12,3) CHECK (capacity_mt IS NULL OR capacity_mt > 0), active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, plant_id, code),
  FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id)
);
-- Every location already in use becomes a master record (no capacity until someone sets it).
INSERT INTO stock_location(tenant_id, plant_id, code, kind)
  SELECT DISTINCT tenant_id, plant_id, location,
         CASE WHEN location ILIKE 'silo%' THEN 'SILO' WHEN location ILIKE 'yard%' THEN 'YARD' WHEN location ILIKE 'bin%' THEN 'BIN' ELSE 'GODOWN' END
  FROM stock_ledger ON CONFLICT DO NOTHING;

-- A location never holds more than its capacity (all items together). Serialised per location like the negative check.
CREATE OR REPLACE FUNCTION stock_within_capacity() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE cap numeric; bal numeric;
BEGIN
  IF NEW.qty_mt <= 0 OR current_user NOT IN ('millos_app', 'millos_platform') THEN RETURN NEW; END IF;
  SELECT capacity_mt INTO cap FROM stock_location WHERE tenant_id = NEW.tenant_id AND plant_id = NEW.plant_id AND code = NEW.location;
  IF cap IS NULL THEN RETURN NEW; END IF;
  PERFORM pg_advisory_xact_lock(hashtextextended('capacity:' || NEW.tenant_id || ':' || NEW.plant_id || ':' || NEW.location, 0));
  SELECT coalesce(sum(qty_mt), 0) INTO bal FROM stock_ledger WHERE tenant_id = NEW.tenant_id AND plant_id = NEW.plant_id AND location = NEW.location;
  IF bal + NEW.qty_mt > cap THEN
    RAISE EXCEPTION 'location over capacity: % holds % of % MT, % more requested', NEW.location, bal, cap, NEW.qty_mt USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER stock_within_capacity BEFORE INSERT ON stock_ledger FOR EACH ROW EXECUTE FUNCTION stock_within_capacity();

-- A transfer is two ledger rows sharing a reference; the database checks they balance at commit.
ALTER TABLE stock_ledger ADD COLUMN transfer_ref text;
CREATE INDEX stock_ledger_transfer ON stock_ledger (tenant_id, transfer_ref) WHERE transfer_ref IS NOT NULL;
CREATE OR REPLACE FUNCTION stock_transfer_balances() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.transfer_ref IS NOT NULL AND (
     SELECT coalesce(sum(qty_mt), 0) <> 0 OR count(*) <> 2 OR count(DISTINCT location) <> 2 OR count(DISTINCT item) <> 1
     FROM stock_ledger WHERE tenant_id = NEW.tenant_id AND transfer_ref = NEW.transfer_ref) THEN
    RAISE EXCEPTION 'transfer % does not balance', NEW.transfer_ref USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER stock_transfer_balances AFTER INSERT ON stock_ledger DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION stock_transfer_balances();

CREATE TABLE stock_count (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  location text NOT NULL, item text NOT NULL,
  book_mt numeric(14,3) NOT NULL, physical_mt numeric(14,3) NOT NULL CHECK (physical_mt >= 0),
  variance_mt numeric(14,3) NOT NULL, variance_pct numeric(9,2) NOT NULL, rate_per_qtl numeric(10,2) NOT NULL, variance_value numeric(14,2) NOT NULL,
  status text NOT NULL CHECK (status IN ('POSTED','PENDING','REJECTED')),
  counted_by text NOT NULL, counted_at timestamptz NOT NULL DEFAULT now(),
  decided_by text, decided_at timestamptz, decision_reason text, posted_mt numeric(14,3),
  CONSTRAINT stock_count_maker_checker CHECK (decided_by IS NULL OR decided_by <> counted_by),
  CONSTRAINT stock_count_reject_reason CHECK (status <> 'REJECTED' OR length(trim(coalesce(decision_reason,''))) > 0),
  FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id)
);
CREATE INDEX stock_count_pending ON stock_count (tenant_id, plant_id) WHERE status = 'PENDING';
-- A decided count is final.
CREATE OR REPLACE FUNCTION stock_count_final() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' OR OLD.status <> 'PENDING' THEN RAISE EXCEPTION 'a decided count is final' USING ERRCODE = 'check_violation'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER stock_count_final BEFORE UPDATE OR DELETE ON stock_count FOR EACH ROW EXECUTE FUNCTION stock_count_final();

CREATE TABLE stock_reorder (
  tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL, item text NOT NULL,
  min_mt numeric(12,3) NOT NULL CHECK (min_mt >= 0), updated_by text NOT NULL, updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, plant_id, item), FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id)
);

SELECT apply_tenant_rls();
