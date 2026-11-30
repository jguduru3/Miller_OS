-- A weighbridge is "last seen" when it last delivered a verified (signed, not manual) reading. Until now nothing set
-- device.last_seen_at, so the weighbridges screen and the "weighbridge silent" alert had nothing to go on.
CREATE OR REPLACE FUNCTION device_seen_on_weighment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT NEW.manual AND NEW.signature IS NOT NULL THEN
    UPDATE device SET last_seen_at = greatest(coalesce(last_seen_at, NEW.captured_at), NEW.captured_at)
    WHERE tenant_id = NEW.tenant_id AND code = NEW.device_id;
  END IF;
  RETURN NULL;
END $$;
CREATE TRIGGER device_seen_on_weighment AFTER INSERT ON weighment FOR EACH ROW EXECUTE FUNCTION device_seen_on_weighment();

-- Whether a device has an active (not revoked) key, without revealing anything else from the private key table.
CREATE OR REPLACE FUNCTION device_is_active(p_code text) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public, pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM device_secret s WHERE s.tenant_id = current_tenant() AND s.device_code = p_code AND s.revoked_at IS NULL)
$$;
