-- Foreign-key checks run without row-level security, so a plain REFERENCES plant(id) let a row of one mill
-- point at another mill's plant (found by the API stress run: a DEMO token opened on the OTHER mill's plant).
-- Composite keys make the database refuse any plant reference that crosses tenants.
ALTER TABLE plant ADD CONSTRAINT plant_tenant_id_key UNIQUE (tenant_id, id);

ALTER TABLE device         ADD CONSTRAINT device_plant_same_tenant         FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id);
ALTER TABLE gate_token     ADD CONSTRAINT gate_token_plant_same_tenant     FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id);
ALTER TABLE production_lot ADD CONSTRAINT production_lot_plant_same_tenant FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id);
ALTER TABLE energy_reading ADD CONSTRAINT energy_reading_plant_same_tenant FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id);
ALTER TABLE stock_ledger   ADD CONSTRAINT stock_ledger_plant_same_tenant   FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id);
