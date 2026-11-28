#!/usr/bin/env bash
# Sandbox test runner: compiles a module's main + test sources against the JUnit shim and runs them.
# In CI/real builds use: mvn verify (real JUnit 5). Test sources are identical.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; OUT="$ROOT/target-sandbox"; rm -rf "$OUT"; mkdir -p "$OUT"/{shim,runner}
javac -d "$OUT/shim" $(find "$ROOT/tools/junit-shim/src" -name '*.java')
javac -d "$OUT/runner" "$ROOT/tools/runner/ShimRunner.java"
CP="$OUT/shim"; RC=0
for MOD in "$@"; do
  echo "== $MOD"; mkdir -p "$OUT/$MOD/main" "$OUT/$MOD/test"
  javac -Xlint:all -Werror -d "$OUT/$MOD/main" -cp "$CP" $(find "$ROOT/$MOD/src/main/java" -name '*.java')
  javac -d "$OUT/$MOD/test" -cp "$CP:$OUT/$MOD/main" $(find "$ROOT/$MOD/src/test/java" -name '*.java')
  CP="$CP:$OUT/$MOD/main"
  if java -cp "$OUT/runner" ShimRunner "$OUT/$MOD/test" "$CP:$OUT/$MOD/test" > "$OUT/$MOD.log" 2>&1; then :; else RC=1; fi
  grep -v "^Picked up" "$OUT/$MOD.log"
done
exit $RC
