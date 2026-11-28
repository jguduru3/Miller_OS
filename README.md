# MillOS

Rice-mill operating platform: gate and weighbridge, paddy purchase, stock, CMR and an owner dashboard.

```
millos/
├── backend/            Spring Boot 3.3 (Java 21) API, modular monolith
│   ├── millos-domain   business rules, plain Java (purchase bill, mass balance, CMR, access policy, …)
│   ├── millos-edge     weighbridge gateway that runs at the mill (indicator → stable reading → API, offline outbox)
│   ├── millos-app      REST API, PostgreSQL with row-level security, Flyway migrations, audit chain
│   └── db-tests        SQL tests for tenant isolation, append-only ledgers, audit chain, sync
├── frontend/           React 19 + TypeScript (Vite) desk and owner app
│   ├── mock/           in-memory mock API with the same contract (no Java or Postgres needed)
│   └── e2e/            Playwright end-to-end run of a full gate intake
├── docs/               architecture, AI, GCP runbook, test report
├── infra/terraform/    GCP: Cloud Run, Cloud SQL, Pub/Sub, …
├── loadtest/           pgbench and k6 load tests
└── docker-compose.yml  local PostgreSQL 16
```

## Prerequisites

- Node.js 20 or newer
- For the real backend: Java 21, Maven 3.9, Docker (for Postgres)

## Option A — frontend only, with the mock API (fastest)

```bash
cd frontend
npm install
npm run dev:mock
```

Open http://localhost:5173, choose a mill and a role, Continue.
The mock also simulates the weighbridge: on the gross/tare step press **Drive a vehicle on**, wait for **Stable**, then **Capture**.

## Option B — full stack

```bash
# 1. Database (creates the millos database and the millos_app / millos_platform roles)
docker compose up -d db

# 2. API on :8080 — Flyway builds the schema and loads the demo mill on first start
cd backend
mvn -q -DskipTests install
mvn -pl millos-app spring-boot:run -Dspring-boot.run.profiles=local

# 3. Weighbridge gateway on :7070, simulator mode (new terminal)
cd backend
java -jar millos-edge/target/millos-edge-0.1.0-SNAPSHOT.jar
#    real indicator instead:  INDICATOR_MODE=tcp INDICATOR_HOST=… INDICATOR_PORT=… java -jar …

# 4. Frontend on :5173 (new terminal)
cd frontend
npm install
npm run dev
```

Sign in with the **Demo Rice Mill**. The second mill exists to check that one mill can never see another's data.

Roles to try: Owner (everything), Gate watchman / Weighbridge operator (gate only), QC lab, Store, Purchase, Accountant, CA.
Each sees only the pages its role allows; the API enforces the same rules.

## Tests

```bash
# frontend
cd frontend
npm test              # unit tests (Vitest)
npm run typecheck
npx playwright install chromium   # once
npm run e2e           # starts the mock + app itself, runs a full intake, screenshots in e2e/screens/

# backend
cd backend
mvn verify            # unit + integration (Testcontainers needs Docker)
db-tests/run.sh 5432  # SQL safety tests against a running Postgres

# against the running full stack (API :8080 with the local profile, edge :7070)
node loadtest/api/features.mjs        # every endpoint step by step: rules, roles, isolation, sync, platform (82 checks)
node loadtest/api/stress.mjs 300 48   # 300 parallel intakes + races on one token, token numbering, read burst
```

## Configuration

| Where | Setting | Default |
|---|---|---|
| frontend `.env.local` | `VITE_API_TARGET` — API the dev server proxies to | `http://localhost:8080` |
| frontend `.env.local` | `VITE_EDGE_URL` — weighbridge gateway | `http://localhost:7070` |
| backend `application-local.yml` | database, dev JWT secret | `localhost:5432/millos` |
| edge (env vars) | `INDICATOR_MODE` sim\|tcp, `HTTP_PORT`, `DEVICE_ID`, `OUTBOX_DIR`, `API_BASE`, `API_TOKEN` | sim, 7070 |

The `local` profile turns off Google Cloud (Pub/Sub, logging) and issues development sign-in tokens from `/dev/login`.
Never enable the `local` profile in a deployed environment.

## Where to make changes

| Change | File |
|---|---|
| Bill formula, deductions | `backend/millos-domain/.../purchase/PurchaseBillCalculator.java` (+ the mock's `computeBill` if you use it) |
| Who may do what | `backend/millos-domain/.../access/AccessPolicy.java` and `frontend/src/lib/access.ts` |
| Mill settings (moisture limits, hamali, commission) | `tenant_setting` table, key `purchase` |
| Gate screens | `frontend/src/pages/Gate.tsx`, `Weighbridge.tsx` |
| Dashboard | `frontend/src/pages/Dashboard.tsx`, `backend/millos-app/.../dashboard/DashboardService.java` |
| Look and feel | `frontend/src/design/theme.css` |
| Languages | `frontend/src/i18n/messages.ts` (English catalogue) + `locales/<code>.ts`; `npm test` fails on any missing string |
| Database schema | new file in `backend/millos-app/src/main/resources/db/migration/` (never edit an applied one) |

## Known limits

- The Spring Boot app now builds and runs against PostgreSQL 16; the Testcontainers integration tests (`GateFlowIT`) still need Docker to run.
- Every screen, form, message and API rule refusal is translated into ten Indian languages (`frontend/src/i18n/locales/`).
  The translations were machine-prepared: have native speakers who know mill work review them before mills use them.
- Stock, CMR and purchase pages are read views plus physical count; production, sales and accounts screens are not built yet.
