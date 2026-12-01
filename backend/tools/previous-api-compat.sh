#!/usr/bin/env bash
# Can the previous release's API run on this release's database? During a canary, and after rolling the API back, the
# previous code runs against the new schema. This prepares every SQL statement of that release's API against this
# release's migrations. Pass the commit production runs (default: 6c43b12). Needs the git history of that commit.
# Usage: bash backend/tools/previous-api-compat.sh [commit] [port]
set -euo pipefail
COMMIT="${1:-6c43b12}"; PORT="${2:-5432}"; HERE="$(cd "$(dirname "$0")" && pwd)"; TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
git -C "$(git -C "$HERE" rev-parse --show-toplevel)" archive "$COMMIT" backend/millos-app/src/main/java | tar -x -C "$TMP"
echo "  previous API: $COMMIT ($(find "$TMP" -name '*.java' | wc -l) source files) against this release's migrations"
CONTRACT_APP_DIR="$TMP/backend/millos-app/src/main/java" python3 "$HERE/sql-contract-check.py" "$PORT"
