# Test report (28 Nov 2026, sandbox)

Environment: 2 vCPU, 7 GB RAM, PostgreSQL 16.15 (`synchronous_commit=on`, fsync on), OpenJDK 21. Maven Central and HashiCorp releases were blocked by the session's network policy, so the Spring Boot layer, Testcontainers tests, Docker image and `terraform validate` were not run.

## Unit tests (test-first: each was seen failing before the code existed)

| Module | Tests | Result |
|---|---|---|
| millos-domain | 43 | 43 passed |
| millos-edge | 10 | 10 passed |

Compiled with `-Xlint:all -Werror`. Tests use JUnit 5 annotations and assertions; in the sandbox they run against a minimal JUnit-compatible shim (`tools/junit-shim`) because the real JUnit jar could not be downloaded. Test sources are unchanged between the two.

One test expectation was corrected before implementation: the stability window becomes stable on reading 7, not 6 (reading 6's window still spans 35 kg).

## Database tests (PostgreSQL 16, real migrations)

| File | Covers | Result |
|---|---|---|
| 10_tenant_isolation | each mill sees only its rows; cross-tenant insert refused; no context = no rows; app role cannot bypass RLS; every tenant table forced; platform role reaches all mills by policy | pass |
| 20_append_only_and_audit | manual weight needs reason; unstable reading refused; weighments cannot be edited/deleted; audit chain verifies; critical action needs reason; superuser tampering detected at the exact entry | pass |
| 30_sync_and_stock | device replay detected; book stock = ledger sum; sign rules on movements; every stock movement emits an outbox event | pass |

Mutation check: six deliberate schema defects (policy USING true, reason check removed, append-only trigger removed, audit hash ignoring a field, sync key not unique, outbox trigger removed). Each was caught by a failing test, then reverted.

## Stress (pgbench, 200 mills, 400k historic movements, 100k historic tokens)

One transaction = a full paddy intake under RLS as `millos_app`: token insert, gate event, gross and tare weighments, stock receipt, audit chain entry, stage update, plus 4 trigger-written outbox events.

| Load | Transactions | Failed | TPS | p50 | p95 | p99 |
|---|---|---|---|---|---|---|
| 8 clients, 30 s | 18,199 | 0 | 606 | 12.4 ms | 23.6 ms | 36.3 ms |
| 32 clients, 30 s | 18,473 | 0 | 615 | 46.9 ms | 96.2 ms | 134.0 ms |
| 64 clients, 30 s | 15,919 | 0 | 529 | 109.2 ms | 235.2 ms | 312.5 ms |
| Owner dashboard, 16 clients, 20 s | 8,329 | 0 | 416 | 36.9 ms | 60.5 ms | 75.5 ms |
| Mixed 80/20, 16 clients, 30 s | 17,253 | 0 | 575 | | | |

Re-run on the final schema (after switching the platform role to an explicit policy): 8 clients, 30 s, 20,818 transactions, 0 failed, 694 TPS, p50 10.9 ms, p95 19.0 ms, p99 27.7 ms, 0 broken audit chains. The other rows were measured on the previous revision, which differed only in that policy.

Integrity after load: 0 broken audit chains across 200 mills (66,414 entries); weighments = outbox weighment events; stock movements (66,414) = outbox stock events; 0 cross-tenant rows.

**Reading:** throughput is CPU-bound at about 610 full intakes per second on 2 vCPUs; more clients only add latency, so pools are kept small. A large mill handles perhaps 100–300 vehicles a day, so this is several orders of magnitude of headroom for the gate path. The dashboard aggregates the stock ledger on every read; at scale this should move to a trigger-maintained balance table (follow-up).

## Not yet verified

- Spring Boot compile, Testcontainers integration tests (`GateFlowIT`: full intake via HTTP, replay idempotency, unstable-weight refusal, cross-mill 404, CA forbidden).
- API load (`loadtest/k6-gate-flow.js`) and isolation soak (`k6-tenant-isolation.js`) on GCP staging.
- `terraform plan`, image build, Cloud Build pipeline.
- Edge gateway TCP/upload glue against a real indicator.

## Frontend (React + TypeScript)

| Layer | What | Result |
|---|---|---|
| Unit (Vitest) | access rules mirror AccessPolicy, offline queue (idempotency keys, replay, rejected vs offline), formatters, 11-language strings, API client errors / 401 / offline | 19 / 19 pass |
| Type check | `tsc --noEmit` strict | clean |
| Production build | `vite build` | 385 kB JS (119 kB gzip) |
| End-to-end (Playwright, against mock API) | sign-in → 6 KPIs → new token → wet load refused (22% moisture) → capture locked until stable → gross → unload → tare (must be below gross) → bill breakdown → gate pass → bill in register → mobile layouts | pass |

Found and fixed by the end-to-end run: an empty, stable platform (0 kg) could be captured as a weight; the gross reading still on the
platform could be captured as tare. Capture now needs a positive reading, and tare must read below the gross weight.

The mock (`frontend/mock/server.mjs`) mirrors the API contract and rules; it is a test double, not a substitute for running the
Spring Boot API against Postgres.

## Local full-stack run (28 Nov 2026, Windows 10, Java 21, PostgreSQL 16.16, Node 24)

First time the Spring Boot API was compiled and run end to end (API + edge gateway + Vite frontend + Postgres).

| Check | Result |
|---|---|
| `mvn install` (domain 47, edge 13 unit tests) | pass |
| `db-tests/run.sh` (3 files, + new cross-mill plant check) | pass |
| Frontend unit / typecheck / build | 19/19, clean, 385 kB |
| `loadtest/api/features.mjs` — every endpoint, rules, 12-role matrix, isolation, sync, platform, edge | 82/82 |
| `loadtest/api/stress.mjs 300 48` — 2,700 writes + 3,000 reads | 0 errors, 10 intakes/s, write p50 395 ms / p95 1.3 s at 48 parallel |
| Races on one token: 25 gross captures / 25 same-key replays / 15 bills / 60 simultaneous opens | 1 weighment / 1 weighment / 1 bill / 60 unique numbers |
| After load: audit chains, cross-tenant rows, duplicate token numbers, receipt = net weight per token | intact, 0, 0, 379/379 match |
| Manual UI walk-through against the real API (owner + watchman, mobile, Telugu) | pass, see i18n gap in README |

Defects found and fixed:

1. API would not start: the GCP starter's Cloud SQL post-processor demanded a database name (`spring.cloud.gcp.sql.enabled: false`).
2. `GateFlowIT` did not compile (`List<SimpleGrantedAuthority>` vs `Collection<GrantedAuthority>`).
3. A mill could open a token on another mill's plant (FK checks bypass RLS) — plant check in `GateService.open` + `V8__plant_same_tenant.sql` composite keys.
4. Concurrent token opens on one plant failed 60% with 409 (`max(token_no)+1` race) — per-plant advisory lock.
5. Billing a token before tare returned 500 (NPE) — now 422 with the rule text.
6. Sync of an unknown token answered `RETRY`, which would wedge the edge outbox forever — now `REJECTED`.
7. A suspended or closed mill kept full API access — `TenantStatusFilter` returns 403 (status cached 30 s).
8. Edge `/sim/load?kg=abc` dropped the connection — now 400.
9. `npm run e2e` could not start on Windows (`spawn npx` ENOENT).

Read latency is pool-bound (8 app connections): p50 ~350 ms at 64 parallel readers on a desktop. Size `DB_APP_POOL` to the Cloud SQL tier.

End-to-end (Playwright, Chromium headless shell): pass against the mock **and** against the real stack (`E2E_BASE=http://localhost:5173`).
Getting there fixed three more test-harness issues: Vite 8 refuses a second dev server per project (runner now passes `--bypass-lock` and prints Vite's error instead of a bare "connection refused"); the mock's moisture refusal had drifted from the domain wording; the run assumed an empty weighbridge, which a real gateway does not guarantee (it now clears the platform first).

## Translation and bug-fix pass (28 Nov 2026)

Every interface string now goes through one typed English catalogue (`frontend/src/i18n/messages.ts`, 311 strings):
pages, forms, drawers, toasts, role names, stage and purchase-type names, the API's business-rule refusals and dashboard
alerts (matched by template, numbers carried over), and the KPI labels the API sends. Each of the ten languages is a
separate chunk loaded on demand (~7 kB gzip; main bundle 383 kB). `npm test` fails if any language lacks a string or
drops a `{placeholder}`, or if a page shows literal English text.

Bugs fixed in this pass:

1. A token could be rejected after it was weighed and unloaded, leaving its stock receipt booked against a rejected load —
   rejection is now allowed only at the gate or quality desk (domain rule + test).
2. One vehicle could hold several open tokens — the API now refuses with the open token's number (mock already did).
3. Demo seed tokens 1105–1107 had weighments but no stock receipts — `V1001__dev_seed_receipts.sql`.
4. Bill button could be pressed twice while a bill was being generated; manual tare at or above gross was only caught
   by the server; Escape did not close drawers; plant could not be changed on a phone.
5. 403 and validation errors showed "Request failed (403)" / framework text — now plain, translated messages.
6. Mock API wording had drifted from the real API (rules, alerts) — aligned so both translate the same way.

Results: frontend 32/32 tests, typecheck clean, build clean; backend unit tests pass; `features.mjs` 86/86;
`stress.mjs` 200×32 no problems; SQL tests 3/3; e2e pass on mock and on the real stack; every weighed token has
its receipt. Translations are machine-prepared and need native-speaker review.
