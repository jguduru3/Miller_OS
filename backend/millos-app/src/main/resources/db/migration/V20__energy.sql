-- Energy: meters (grid, solar generation, diesel generator) read as their cumulative register, in date order, never back.
-- A day's units are the register difference times the meter's multiplying factor. Readings are never changed.

CREATE TABLE energy_meter (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  code text NOT NULL, kind text NOT NULL CHECK (kind IN ('GRID','SOLAR','DG')), consumer_no text,
  multiplier numeric(10,3) NOT NULL DEFAULT 1 CHECK (multiplier > 0), opening_kwh numeric(14,1) NOT NULL DEFAULT 0 CHECK (opening_kwh >= 0),
  status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REPLACED')), replaced_reason text,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, code),
  CONSTRAINT energy_meter_replaced_reason CHECK (status = 'ACTIVE' OR length(trim(coalesce(replaced_reason, ''))) >= 10)
);

CREATE TABLE energy_meter_reading (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), meter_id uuid NOT NULL REFERENCES energy_meter(id),
  reading_date date NOT NULL, register_kwh numeric(14,1) NOT NULL CHECK (register_kwh >= 0), diesel_litres numeric(10,1) CHECK (diesel_litres >= 0),
  read_by text NOT NULL, read_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (meter_id, reading_date)
);

CREATE OR REPLACE FUNCTION energy_reading_forward() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE last energy_meter_reading; m energy_meter;
BEGIN
  IF TG_OP <> 'INSERT' THEN RAISE EXCEPTION 'meter readings are never changed' USING ERRCODE = 'check_violation'; END IF;
  SELECT * INTO m FROM energy_meter WHERE id = NEW.meter_id;
  IF m.status <> 'ACTIVE' THEN RAISE EXCEPTION 'meter % was replaced; read the new meter', m.code USING ERRCODE = 'check_violation'; END IF;
  IF NEW.diesel_litres IS NOT NULL AND m.kind <> 'DG' THEN RAISE EXCEPTION 'diesel is recorded only for a generator' USING ERRCODE = 'check_violation'; END IF;
  SELECT * INTO last FROM energy_meter_reading WHERE meter_id = NEW.meter_id ORDER BY reading_date DESC LIMIT 1;
  IF last.id IS NOT NULL AND NEW.reading_date <= last.reading_date THEN
    RAISE EXCEPTION 'readings go in date order (last %)', last.reading_date USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.register_kwh < coalesce(last.register_kwh, m.opening_kwh) THEN
    RAISE EXCEPTION 'meter cannot go back (% after %)', NEW.register_kwh, coalesce(last.register_kwh, m.opening_kwh) USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER energy_reading_forward BEFORE INSERT OR UPDATE OR DELETE ON energy_meter_reading FOR EACH ROW EXECUTE FUNCTION energy_reading_forward();

-- Units for each reading: difference from the previous reading (or the meter's opening register) x multiplying factor.
CREATE VIEW energy_meter_units WITH (security_invoker = true) AS
  SELECT r.tenant_id, m.plant_id, r.meter_id, m.kind, r.reading_date,
         round((r.register_kwh - coalesce(lag(r.register_kwh) OVER w, m.opening_kwh)) * m.multiplier, 2) AS kwh, r.diesel_litres
  FROM energy_meter_reading r JOIN energy_meter m ON m.id = r.meter_id
  WINDOW w AS (PARTITION BY r.meter_id ORDER BY r.reading_date);

-- Energy per plant per day: from meters where a plant has meter readings that day, else the older daily totals table.
CREATE VIEW energy_day WITH (security_invoker = true) AS
  WITH metered AS (
    SELECT tenant_id, plant_id, reading_date,
           sum(kwh) FILTER (WHERE kind = 'GRID') AS grid_kwh, sum(kwh) FILTER (WHERE kind = 'SOLAR') AS solar_kwh,
           sum(kwh) FILTER (WHERE kind = 'DG') AS dg_kwh, sum(diesel_litres) AS diesel_litres
    FROM energy_meter_units GROUP BY tenant_id, plant_id, reading_date)
  SELECT tenant_id, plant_id, reading_date, coalesce(grid_kwh, 0) AS grid_kwh, coalesce(solar_kwh, 0) AS solar_kwh, coalesce(dg_kwh, 0) AS dg_kwh,
         coalesce(diesel_litres, 0) AS diesel_litres FROM metered
  UNION ALL
  SELECT e.tenant_id, e.plant_id, e.reading_date, e.grid_kwh, e.solar_kwh, 0, 0 FROM energy_reading e
  WHERE NOT EXISTS (SELECT 1 FROM metered x WHERE x.tenant_id = e.tenant_id AND x.plant_id = e.plant_id AND x.reading_date = e.reading_date);

SELECT apply_tenant_rls();
