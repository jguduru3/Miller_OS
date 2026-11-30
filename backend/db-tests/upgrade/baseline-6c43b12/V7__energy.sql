-- Daily energy meter readings per plant (solar and grid), used for kWh per MT of paddy.
CREATE TABLE energy_reading (tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id), reading_date date NOT NULL,
  solar_kwh numeric(12,2) NOT NULL DEFAULT 0 CHECK (solar_kwh >= 0), grid_kwh numeric(12,2) NOT NULL DEFAULT 0 CHECK (grid_kwh >= 0),
  PRIMARY KEY (tenant_id, plant_id, reading_date));
SELECT apply_tenant_rls();
