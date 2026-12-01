#!/usr/bin/env python3
"""
SQL contract check: every SQL statement written in the Spring app (JdbcClient .sql("...") strings and text blocks)
is PREPAREd by PostgreSQL against the real migrated schema, as the application role it runs under in production.
Catches wrong table or column names, type mismatches, missing grants and syntax errors without compiling Java.

Usage: tools/sql-contract-check.py [port]   (needs psql; creates and drops database sqlcheck)
"""
import os, re, subprocess, sys, glob

PORT = sys.argv[1] if len(sys.argv) > 1 else "5432"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = os.environ.get("CONTRACT_APP_DIR") or os.path.join(ROOT, "millos-app", "src", "main", "java")  # another release's code, to check it against this schema
MIG = os.environ.get("CONTRACT_MIGRATIONS_DIR") or os.path.join(ROOT, "millos-app", "src", "main", "resources", "db", "migration")
ENV = dict(os.environ, PGPASSWORD=os.environ.get("PGPASSWORD", "postgres"))
PSQL = ["psql", "-h", "localhost", "-p", PORT, "-U", "postgres", "-X", "-q", "-v", "ON_ERROR_STOP=1"]
# Statements that need the platform role (cross-tenant reads, tenant table) run as millos_platform.
PLATFORM_FILES = ("PlatformTenantController", "TenantStatusFilter", "DevAuthController", "MeController", "UserDirectory", "OutboxRelay", "NightlyOps")


def psql(db, sql, check=True):
    r = subprocess.run(PSQL + ["-d", db], input=sql, text=True, capture_output=True, env=ENV)
    if check and r.returncode != 0:
        raise SystemExit(f"psql failed: {r.stderr}")
    return r


def statements():
    for path in sorted(glob.glob(os.path.join(APP, "**", "*.java"), recursive=True)):
        src = open(path, encoding="utf-8").read()
        name = os.path.basename(path)[:-5]
        for m in re.finditer(r'\.sql\(\s*"""\n(.*?)"""', src, re.S):
            yield name, src[:m.start()].count("\n") + 1, m.group(1)
        for m in re.finditer(r'\.sql\(\s*"((?:[^"\\\n]|\\.)*)"\s*\)', src):
            yield name, src[:m.start()].count("\n") + 1, m.group(1).replace('\\"', '"')


def to_prepared(sql):
    out, n, i, q = [], 0, 0, False
    while i < len(sql):
        c = sql[i]
        if c == "'":
            q = not q
        if c == "?" and not q:
            n += 1
            out.append(f"${n}")
        else:
            out.append(c)
        i += 1
    return "".join(out).strip().rstrip(";"), n


def main():
    psql("postgres", "DROP DATABASE IF EXISTS sqlcheck; CREATE DATABASE sqlcheck;")
    for m in sorted(glob.glob(os.path.join(MIG, "V*.sql")), key=lambda p: int(re.search(r"V(\d+)", p).group(1))):
        r = subprocess.run(PSQL + ["-d", "sqlcheck", "-f", m], text=True, capture_output=True, env=ENV)
        if r.returncode != 0:
            raise SystemExit(f"migration {os.path.basename(m)} failed: {r.stderr}")
    ok, failed = 0, []
    for i, (name, line, sql) in enumerate(statements()):
        prepared, _ = to_prepared(sql)
        role = "millos_platform" if name.startswith(PLATFORM_FILES) else "millos_app"
        script = (f"SET ROLE {role};\nSELECT set_config('app.tenant_id','00000000-0000-0000-0000-000000000001', false);\n"
                  f"PREPARE s{i} AS {prepared};\nDEALLOCATE s{i};\n")
        r = psql("sqlcheck", script, check=False)
        if r.returncode == 0:
            ok += 1
        else:
            err = next((l for l in r.stderr.splitlines() if "ERROR" in l), r.stderr.strip())
            failed.append(f"{name}.java:{line} [{role}] {err}\n      {' '.join(prepared.split())[:160]}")
    psql("postgres", "DROP DATABASE IF EXISTS sqlcheck;")
    for f in failed:
        print("  FAIL", f)
    print(f"SQL contract: {ok + len(failed)} statements  passed: {ok}  failed: {len(failed)}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
