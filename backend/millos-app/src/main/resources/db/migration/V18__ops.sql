-- Operations: a nightly integrity report across all mills, and retention that prunes only working data.
-- Books of account, GST and stock records are kept for at least 72 months (CGST Act s.36) and are never pruned here.

-- Each row is a problem found; no rows means every check passed. Runs as millos_platform (cross-mill) in the nightly job
-- and in the restore drill. These checks repeat rules the database already enforces, to catch anything that slipped past
-- them (a manual fix by support, a restore from a damaged backup).
CREATE OR REPLACE FUNCTION ops_integrity_report() RETURNS TABLE (tenant_id uuid, check_name text, detail text)
LANGUAGE plpgsql STABLE SET search_path = public, pg_temp AS $$
DECLARE t record; broken bigint;
BEGIN
  FOR t IN SELECT id, code FROM tenant LOOP
    PERFORM set_config('app.tenant_id', t.id::text, true);
    broken := audit_verify(t.id);
    IF broken IS NOT NULL THEN
      tenant_id := t.id; check_name := 'audit_chain'; detail := 'audit chain broken at entry ' || broken || ' (mill ' || t.code || ')'; RETURN NEXT;
    END IF;
  END LOOP;
  PERFORM set_config('app.tenant_id', '', true);

  RETURN QUERY SELECT NULL::uuid, 'row_level_security'::text, 'table ' || c.relname || ' has a tenant_id but row-level security is not forced'
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relkind = 'r'
      AND EXISTS (SELECT 1 FROM information_schema.columns col WHERE col.table_schema = 'public' AND col.table_name = c.relname AND col.column_name = 'tenant_id')
      AND NOT (c.relrowsecurity AND c.relforcerowsecurity);

  RETURN QUERY SELECT s.tenant_id, 'negative_stock'::text, s.item || ' at ' || s.location || ' is ' || s.qty_mt || ' MT'
    FROM stock_balance s WHERE s.qty_mt < 0;
  RETURN QUERY SELECT b.tenant_id, 'invoice_over_settled'::text, 'invoice ' || b.invoice_no || ' settled ' || b.settled || ' of ' || b.total
    FROM invoice_balance b WHERE b.settled > b.total;
  RETURN QUERY SELECT b.tenant_id, 'bill_over_paid'::text, 'bill ' || b.bill_no || ' paid or pending ' || (b.paid + b.pending) || ' of ' || b.net_payable
    FROM bill_balance b WHERE b.paid + b.pending > b.net_payable;
  RETURN QUERY SELECT a.tenant_id, 'cmr_over_delivered'::text,
      'CMR ' || a.season || ' ' || a.agency || ': ' || coalesce(k.out, 0) || ' MT accepted or at depot against ' || round(r.received_mt * a.outturn_pct / 100, 3) || ' MT owed'
    FROM cmr_agreement a JOIN cmr_received r ON r.agreement_id = a.id
    LEFT JOIN LATERAL (SELECT sum(rice_mt) AS out FROM cmr_ack x WHERE x.agreement_id = a.id AND x.result IN ('ACCEPTED','PENDING')) k ON true
    WHERE coalesce(k.out, 0) > round(r.received_mt * a.outturn_pct / 100, 3) + 0.001;
  RETURN QUERY SELECT NULL::uuid, 'outbox_backlog'::text, count(*) || ' events waiting more than an hour to be published'
    FROM outbox_event WHERE published_at IS NULL AND created_at < now() - interval '1 hour' HAVING count(*) > 0;
END $$;
REVOKE ALL ON FUNCTION ops_integrity_report() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION ops_integrity_report() TO millos_platform;

-- Retention: published outbox events after 30 days, AI prediction snapshots after 400 days. Nothing else.
-- Sync receipts are kept: they stop a desk that was offline for weeks from applying an old command twice.
-- Batched (at most 50,000 rows per table per run) so a first run on a large backlog never holds long locks.
-- Runs as the caller (millos_platform, which may delete across mills). Not SECURITY DEFINER: the migration owner is not a
-- superuser in production, and forced row-level security would make a definer function see, and prune, nothing.
CREATE OR REPLACE FUNCTION retention_prune(p_dry_run boolean DEFAULT true) RETURNS TABLE (table_name text, rows bigint)
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE n bigint;
BEGIN
  IF p_dry_run THEN
    RETURN QUERY SELECT 'outbox_event'::text, count(*) FROM outbox_event WHERE published_at IS NOT NULL AND published_at < now() - interval '30 days';
    RETURN QUERY SELECT 'ai_prediction'::text, count(*) FROM ai_prediction WHERE created_at < now() - interval '400 days';
    RETURN;
  END IF;
  DELETE FROM outbox_event WHERE id IN (SELECT id FROM outbox_event WHERE published_at IS NOT NULL AND published_at < now() - interval '30 days' ORDER BY id LIMIT 50000);
  GET DIAGNOSTICS n = ROW_COUNT; table_name := 'outbox_event'; rows := n; RETURN NEXT;
  DELETE FROM ai_prediction WHERE ctid IN (SELECT ctid FROM ai_prediction WHERE created_at < now() - interval '400 days' LIMIT 50000);
  GET DIAGNOSTICS n = ROW_COUNT; table_name := 'ai_prediction'; rows := n; RETURN NEXT;
END $$;
REVOKE ALL ON FUNCTION retention_prune(boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION retention_prune(boolean) TO millos_platform;

-- Monthly partitions for the two high-volume journals, created ahead of time by the nightly job. Only future months:
-- the current month's rows are already in the default partition. Each new partition gets the same row-level security
-- as every other table (apply_tenant_rls), which the integrity report checks. Runs as the migration owner, which owns the
-- tables; the platform role may only call it.
CREATE OR REPLACE FUNCTION ops_ensure_partitions(p_months_ahead int DEFAULT 2) RETURNS SETOF text
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE tbl text; m int; lo date; hi date; part text;
BEGIN
  IF p_months_ahead NOT BETWEEN 1 AND 12 THEN RAISE EXCEPTION 'months ahead must be 1 to 12'; END IF;
  FOREACH tbl IN ARRAY ARRAY['gate_event','stock_ledger'] LOOP
    FOR m IN 1..p_months_ahead LOOP
      lo := (date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata') + make_interval(months => m))::date;
      hi := (lo + interval '1 month')::date;
      part := format('%s_y%sm%s', tbl, to_char(lo, 'YYYY'), to_char(lo, 'MM'));
      IF to_regclass(part) IS NULL THEN
        EXECUTE format('CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)', part, tbl, lo::timestamptz, hi::timestamptz);
        RETURN NEXT part;
      END IF;
    END LOOP;
  END LOOP;
  PERFORM apply_tenant_rls();
END $$;
REVOKE ALL ON FUNCTION ops_ensure_partitions(int) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION ops_ensure_partitions(int) TO millos_platform;
