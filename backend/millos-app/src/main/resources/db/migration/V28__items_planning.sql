-- The mill's item catalogue (with presets for basmati grades) and production plans by day and shift.

CREATE TABLE item_master (
  tenant_id uuid NOT NULL REFERENCES tenant(id),
  code text NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9-]{1,39}$'),
  name text NOT NULL CHECK (length(trim(name)) BETWEEN 2 AND 80),
  kind text NOT NULL CHECK (kind IN ('PADDY','RICE','BROKEN','BYPRODUCT','OTHER')),
  variety text, grade text, length_band text,
  hsn text CHECK (hsn IS NULL OR hsn ~ '^[0-9]{4,8}$'),
  active boolean NOT NULL DEFAULT true,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), updated_by text, updated_at timestamptz,
  PRIMARY KEY (tenant_id, code)
);

CREATE TABLE production_plan (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  plan_date date NOT NULL, shift text NOT NULL CHECK (shift IN ('A','B','C')),
  variety text NOT NULL CHECK (length(trim(variety)) > 0),
  planned_paddy_mt numeric(10,3) NOT NULL CHECK (planned_paddy_mt > 0 AND planned_paddy_mt <= 1000),
  target_yield_pct numeric(5,2) NOT NULL CHECK (target_yield_pct BETWEEN 40 AND 80),
  line text, note text,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), updated_by text, updated_at timestamptz,
  UNIQUE (tenant_id, plant_id, plan_date, shift, variety)
);

-- When a shift ends, in India's time: A 06-14, B 14-22, C 22-06 the next morning.
CREATE FUNCTION plan_shift_end(d date, s text) RETURNS timestamptz LANGUAGE sql IMMUTABLE AS $$
  SELECT ((d + CASE s WHEN 'A' THEN time '14:00' WHEN 'B' THEN time '22:00' ELSE time '06:00' END)
          + CASE WHEN s = 'C' THEN interval '1 day' ELSE interval '0' END) AT TIME ZONE 'Asia/Kolkata'
$$;

-- A plan is a promise made before the shift: none for a shift already over, and none changed or removed after it.
CREATE FUNCTION production_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP IN ('UPDATE','DELETE') AND plan_shift_end(OLD.plan_date, OLD.shift) <= now() THEN
    RAISE EXCEPTION 'The plan for shift % on % cannot change after the shift has ended', OLD.shift, OLD.plan_date;
  END IF;
  IF TG_OP IN ('INSERT','UPDATE') AND plan_shift_end(NEW.plan_date, NEW.shift) <= now() THEN
    RAISE EXCEPTION 'Shift % on % has already ended; plan a shift that is still to come or running', NEW.shift, NEW.plan_date;
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER production_plan_guard BEFORE INSERT OR UPDATE OR DELETE ON production_plan FOR EACH ROW EXECUTE FUNCTION production_plan_guard();

SELECT apply_tenant_rls();
