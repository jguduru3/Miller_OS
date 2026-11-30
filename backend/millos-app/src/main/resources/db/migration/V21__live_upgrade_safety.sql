-- Live upgrade safety. V9 made signed weighbridge readings the default ("missing setting means required"). For a mill
-- already running when that arrives, whose weighbridges do not yet sign their readings, every automatic weighment would be
-- refused the moment the release deploys. So: mills that exist now, have no weighbridge key registered and have not chosen
-- a weighbridge setting keep today's behaviour (unsigned readings accepted). It shows in Mill settings, set by this
-- upgrade, and the owner switches it on once the edge gateways sign. Mills with keys, mills that chose, and every mill
-- created after this keep the secure default.
INSERT INTO tenant_setting(tenant_id, key, value, updated_by)
SELECT t.id, 'weighbridge', '{"requireSignedReadings": false}'::jsonb, 'MillOS upgrade (V21): kept unsigned readings until gateways are installed'
FROM tenant t
WHERE NOT EXISTS (SELECT 1 FROM device_secret s WHERE s.tenant_id = t.id)
  AND NOT EXISTS (SELECT 1 FROM tenant_setting x WHERE x.tenant_id = t.id AND x.key = 'weighbridge')
ON CONFLICT (tenant_id, key) DO NOTHING;
