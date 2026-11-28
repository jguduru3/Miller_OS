-- Test helpers (sandbox and CI). Each test file runs in its own fresh database.
CREATE OR REPLACE FUNCTION pg_temp.check(cond boolean, msg text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN IF cond IS DISTINCT FROM true THEN RAISE EXCEPTION 'ASSERTION FAILED: %', msg; END IF; END $$;
