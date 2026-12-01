-- LOCAL DEVELOPMENT ONLY. A known key for weighbridge WB-1 at the DEMO mill, so the edge gateway in simulator mode can
-- sign readings without registering a device first. Start the gateway with:
--   DEVICE_ID=WB-1 DEVICE_KEY=local-dev-weighbridge-key-WB-1-change-me java -jar millos-edge/target/millos-edge-0.1.0-SNAPSHOT.jar
-- Real mills register each weighbridge with POST /api/v1/devices/weighbridges, which returns a random key once.
INSERT INTO device(tenant_id, plant_id, kind, code)
  VALUES ('d0000000-0000-4000-8000-000000000001', 'e0000000-0000-4000-8000-000000000001', 'WEIGHBRIDGE', 'WB-1')
  ON CONFLICT (tenant_id, code) DO NOTHING;
INSERT INTO device_secret(tenant_id, device_code, hmac_key)
  VALUES ('d0000000-0000-4000-8000-000000000001', 'WB-1', convert_to('local-dev-weighbridge-key-WB-1-change-me', 'UTF8'))
  ON CONFLICT (tenant_id, device_code) DO NOTHING;
