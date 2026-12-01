-- Branding a mill (its name on screen, its colour, its dashboard tiles) and demo mills for sales demonstrations.

ALTER TABLE tenant ADD COLUMN demo boolean NOT NULL DEFAULT false;

CREATE TABLE mill_branding (
  tenant_id uuid PRIMARY KEY REFERENCES tenant(id),
  display_name text CHECK (display_name IS NULL OR length(trim(display_name)) BETWEEN 2 AND 40),
  primary_color text CHECK (primary_color IS NULL OR primary_color ~ '^#[0-9a-f]{6}$'),
  dashboard_tiles text[] CHECK (dashboard_tiles IS NULL OR cardinality(dashboard_tiles) BETWEEN 1 AND 12),
  updated_by text NOT NULL, updated_at timestamptz NOT NULL DEFAULT now()
);
SELECT apply_tenant_rls();

-- A demo mill's starting data: Indian names and realistic quantities, so a prospect sees a working mill at once.
-- Runs for a mill with no data yet (refuses otherwise), inside that mill's tenant context, so every rule and
-- trigger applies exactly as for a real mill.
CREATE OR REPLACE FUNCTION seed_demo_mill(p_tenant uuid, p_by text) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE pl uuid; g1 uuid; g2 uuid; m uuid;
BEGIN
  IF NOT EXISTS (SELECT 1 FROM tenant WHERE id = p_tenant) THEN RAISE EXCEPTION 'No mill %', p_tenant; END IF;
  PERFORM set_config('app.tenant_id', p_tenant::text, true);
  SELECT id INTO pl FROM plant WHERE tenant_id = p_tenant ORDER BY code LIMIT 1;
  IF pl IS NULL THEN RAISE EXCEPTION 'The mill has no plant'; END IF;
  IF EXISTS (SELECT 1 FROM party WHERE tenant_id = p_tenant) OR EXISTS (SELECT 1 FROM stock_ledger WHERE tenant_id = p_tenant) THEN
    RAISE EXCEPTION 'The mill already has data; demo data goes only into a new mill';
  END IF;

  INSERT INTO stock_location(tenant_id, plant_id, code, kind, capacity_mt) VALUES
    (p_tenant, pl, 'Silo 1', 'SILO', 500), (p_tenant, pl, 'Silo 2', 'SILO', 500), (p_tenant, pl, 'Godown A', 'GODOWN', 300),
    (p_tenant, pl, 'Godown B', 'GODOWN', 200), (p_tenant, pl, 'Packing store', 'GODOWN', 120), (p_tenant, pl, 'Yard', 'YARD', NULL);

  INSERT INTO party(tenant_id, kind, name, phone) VALUES
    (p_tenant, 'FARMER', 'Gurpreet Singh', '9876501234'), (p_tenant, 'FARMER', 'Sukhdev Singh', '9876502345'),
    (p_tenant, 'FARMER', 'Balwinder Kaur', '9876503456'), (p_tenant, 'FARMER', 'K. Ramulu', '9848012345'),
    (p_tenant, 'FARMER', 'B. Yadaiah', '9848023456'), (p_tenant, 'BROKER', 'Gupta Brokers', '9810012345'),
    (p_tenant, 'TRADER', 'Harjit Traders', '9814012345'), (p_tenant, 'TRANSPORTER', 'Sharma Roadlines', '9815012345'),
    (p_tenant, 'AGENCY', 'State Civil Supplies Corporation', NULL);
  INSERT INTO party(tenant_id, kind, name, gstin, state_code, credit_limit_inr, phone) VALUES
    (p_tenant, 'CUSTOMER', 'Northline Traders', '36AAFCN1234K1Z2', '36', 1500000, '9849012345'),
    (p_tenant, 'CUSTOMER', 'Aarav Foods Pvt Ltd', '27AAKCA5678M1Z9', '27', 2500000, '9820012345'),
    (p_tenant, 'CUSTOMER', 'Deccan Wholesale', '36AAHFD4321P1Z7', '36', 800000, NULL),
    (p_tenant, 'CUSTOMER', 'Walk-in buyer', NULL, '36', 0, NULL);

  INSERT INTO stock_ledger(tenant_id, plant_id, location, item, movement, qty_mt, bags, rate_per_qtl, reference) VALUES
    (p_tenant, pl, 'Silo 1', 'PADDY-1121', 'OPENING', 320, 8000, 3900, 'Demo opening balance'),
    (p_tenant, pl, 'Silo 2', 'PADDY-1509', 'OPENING', 180, 4500, 3300, 'Demo opening balance'),
    (p_tenant, pl, 'Packing store', 'RICE-HEAD-1121', 'OPENING', 42, 1680, 9200, 'Demo opening balance'),
    (p_tenant, pl, 'Godown A', 'BROKEN-RICE', 'OPENING', 18, 720, 2600, 'Demo opening balance'),
    (p_tenant, pl, 'Godown B', 'BRAN', 'OPENING', 14, 350, 1800, 'Demo opening balance');

  INSERT INTO qc_spec(tenant_id, code, name, variety, limits, created_by) VALUES
    (p_tenant, 'BASMATI-1121', 'Basmati 1121 (export)', '1121',
     '[{"parameter":"moisturePct","max":14,"severity":"FAIL"},{"parameter":"brokenPct","max":5,"severity":"FAIL"},{"parameter":"brokenPct","max":4,"severity":"WATCH"},{"parameter":"chalkyPct","max":6,"severity":"WATCH"}]',
     p_by);

  INSERT INTO machine(tenant_id, plant_id, code, name, kind, line, created_by) VALUES
    (p_tenant, pl, 'PRE-1', 'Pre-cleaner', 'PRECLEANER', 'Line 1', p_by), (p_tenant, pl, 'HUSK-1', 'Rubber roll husker', 'HUSKER', 'Line 1', p_by),
    (p_tenant, pl, 'WHT-1', 'Whitener', 'WHITENER', 'Line 1', p_by), (p_tenant, pl, 'SRT-1', 'Colour sorter (Sortex)', 'SORTER', 'Line 1', p_by),
    (p_tenant, pl, 'BLR-1', 'Parboiling boiler', 'BOILER', NULL, p_by), (p_tenant, pl, 'WB-1', 'Weighbridge 60 T', 'WEIGHBRIDGE', NULL, p_by);
  SELECT id INTO m FROM machine WHERE tenant_id = p_tenant AND code = 'HUSK-1';
  INSERT INTO maintenance_task(tenant_id, machine_id, title, interval_hours, created_by) VALUES (p_tenant, m, 'Rubber roll replacement', 600, p_by);
  SELECT id INTO m FROM machine WHERE tenant_id = p_tenant AND code = 'BLR-1';
  INSERT INTO maintenance_task(tenant_id, machine_id, title, statutory, created_by) VALUES (p_tenant, m, 'IBR boiler inspection', true, p_by);
  SELECT id INTO m FROM machine WHERE tenant_id = p_tenant AND code = 'WB-1';
  INSERT INTO maintenance_task(tenant_id, machine_id, title, statutory, created_by) VALUES (p_tenant, m, 'Legal Metrology verification', true, p_by);

  INSERT INTO energy_meter(tenant_id, plant_id, code, kind, consumer_no, multiplier, opening_kwh, created_by) VALUES
    (p_tenant, pl, 'HT-1', 'GRID', 'HT-MRG-1042', 200, 18450, p_by), (p_tenant, pl, 'SOLAR-1', 'SOLAR', NULL, 1, 0, p_by);

  INSERT INTO gang(id, tenant_id, plant_id, name, created_by) VALUES (gen_random_uuid(), p_tenant, pl, 'Mallesh gang', p_by) RETURNING id INTO g1;
  INSERT INTO gang(id, tenant_id, plant_id, name, created_by) VALUES (gen_random_uuid(), p_tenant, pl, 'Raju gang', p_by) RETURNING id INTO g2;
  INSERT INTO worker(tenant_id, plant_id, code, name, kind, daily_rate, gang_id, is_leader, created_by) VALUES
    (p_tenant, pl, 'H-01', 'N. Mallesh', 'HAMALI', NULL, g1, true, p_by), (p_tenant, pl, 'H-02', 'K. Venkatesh', 'HAMALI', NULL, g1, false, p_by),
    (p_tenant, pl, 'H-03', 'B. Raju', 'HAMALI', NULL, g2, true, p_by), (p_tenant, pl, 'H-04', 'S. Srinu', 'HAMALI', NULL, g2, false, p_by),
    (p_tenant, pl, 'P-01', 'Ramesh Kumar', 'PERMANENT', 650, NULL, false, p_by), (p_tenant, pl, 'C-01', 'Ravi Kumar', 'CASUAL', 500, NULL, false, p_by);

  INSERT INTO mill_branding(tenant_id, display_name, primary_color, updated_by) VALUES (p_tenant, NULL, '#b45309', p_by);
  UPDATE tenant SET demo = true WHERE id = p_tenant;
  PERFORM audit_append(p_by, 'platform.demo.seed', 'Demo data', NULL, 'parties, customers, stock, QC spec, machines, meters, workers', NULL);
END $$;
REVOKE ALL ON FUNCTION seed_demo_mill(uuid, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION seed_demo_mill(uuid, text) TO millos_platform;
