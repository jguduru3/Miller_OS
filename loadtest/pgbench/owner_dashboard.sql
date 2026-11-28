-- What the owner's command centre reads, per mill, under row-level security.
\set m random(1, 200)
BEGIN;
SELECT set_config('app.tenant_id', '00000000-0000-0000-0000-' || lpad(:m::text, 12, '0'), true);
SELECT location, item, qty_mt FROM stock_balance;
SELECT stage, count(*) FROM gate_token WHERE stage NOT IN ('EXITED','REJECTED') GROUP BY stage;
SELECT actor, action, created_at FROM audit_log WHERE tenant_id = current_tenant() ORDER BY seq DESC LIMIT 20;
COMMIT;
