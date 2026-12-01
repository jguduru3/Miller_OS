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

# 3. Weighbridge gateway on :7070, simulator mode (new terminal). It signs every stable reading with the
#    weighbridge key; the API refuses live weights that are not signed. The local key below is seeded for DEMO / WB-1.
cd backend
DEVICE_ID=WB-1 DEVICE_KEY=local-dev-weighbridge-key-WB-1-change-me java -jar millos-edge/target/millos-edge-0.1.0-SNAPSHOT.jar
#    real indicator instead:  INDICATOR_MODE=tcp INDICATOR_HOST=… INDICATOR_PORT=… DEVICE_ID=… DEVICE_KEY=… java -jar …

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
python3 tools/sql-contract-check.py 5432   # every SQL statement in the API prepared against the real schema as millos_app
tools/service-harness/run.sh 5432          # the real gate, production, QC, inventory, sales, accounts and admin services, the sign-in user directory (and every controller, compiled) run against PostgreSQL (no Maven needed)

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
| edge (env vars) | `INDICATOR_MODE` sim\|tcp, `HTTP_PORT`, `HTTP_BIND`, `ALLOWED_ORIGIN`, `DEVICE_ID`, `DEVICE_KEY`, `OUTBOX_DIR`, `API_BASE`, `API_TOKEN` | sim, 7070, 127.0.0.1, http://localhost:5173 |
| mill setting `weighbridge` | `requireSignedReadings`, `maxReadingAgeSeconds` | true, 900 |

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

## Production

| Call | What it does |
|---|---|
| `POST /api/v1/production/lots` `{plantId, kind, variety}` | opens a lot: `MILL-U1-0001`, `PARB-…`, `SRTX-…`, `PACK-…` |
| `POST …/lots/{id}/inputs` `{location, item, kg, sourceLotId?}` | issues material from stock (never below zero); `sourceLotId` links lots for traceability |
| `POST …/lots/{id}/outputs` `{fraction, kg, location}` | records HEAD_RICE, BROKEN, REJECTION, BRAN, HUSK, MOISTURE_LOSS, OTHER and posts them to stock |
| `POST …/lots/{id}/reversals` `{movementId, reason}` | approver undoes one entry in full; stock goes back where it came from |
| `POST …/lots/{id}/close` `{reason?}` | mass balance; outside tolerance (mill setting `production.massBalanceTolerancePct`, default 1%) only an approver closes, with a reason |
| `POST …/lots/{id}/reopen` `{reason}` | approver reopens a closed lot for a correction |
| `GET …/plants/{plantId}/lots?status=`, `GET …/lots/{id}` | lot register; lot detail with journal, live balance, QC results, upstream and downstream lots |

Outputs can never exceed input, government (CMR, job-work) material never shares a lot with the mill's own and its output stays
custody stock, and the journal is append-only. The database enforces these itself as well as the API.
Approvers: owner, mill manager, production manager.

## QC lab

| Call | What it does |
|---|---|
| `POST /api/v1/qc/specs` `{code, variety?, buyer?, limits:[{parameter, min?, max?, severity: FAIL\|WATCH}]}` | specification; changing it makes a new version, old results keep the limits they were judged by |
| `POST /api/v1/qc/tests` `{lotId? \| plantId, specId?, results:{brokenPct: 4.2, …}, retestOfId?}` | records a result; the verdict is computed (spec chosen, else the lot's variety, else `DEFAULT`) |
| `GET /api/v1/qc/plants/{plantId}/tests`, `GET /api/v1/qc/lots/{lotId}/status` | lab register; lot status `NOT_TESTED`, `RELEASED`, `HELD`, `RELEASED_UNDER_CONCESSION` |
| `POST /api/v1/qc/lots/{lotId}/release` `{reason}` | owner or mill manager (not the tester) releases a failed lot under a written concession |
| `GET /api/v1/qc/tests/{id}/certificate` | certificate of analysis data, only for a released result |

Results are never edited (the database refuses it); a correction is a re-test. A lot whose latest test failed is on QC hold:
the database refuses to issue it into the next lot (for example sortex into packing) until a re-test passes or a concession is recorded.

## Inventory

| Call | What it does |
|---|---|
| `GET/POST /api/v1/stock/…locations` | silos, godowns, yard per plant with capacity; the database never fills a location beyond it |
| `POST /api/v1/stock/transfers` `{plantId, from, to, item, qtyMt}` | moves stock as one numbered transfer (`TR-U1-00001`); both sides must balance |
| `POST /api/v1/stock/counts` | physical count: within tolerance (mill setting `inventory.countApprovalPct`, default 0.5%) the book is corrected at once |
| `POST /api/v1/stock/counts/{id}/decision` `{approve, reason}` | beyond tolerance: owner or mill manager (not the counter) approves, correcting to today's book, or rejects with a reason |
| `GET …/ageing`, `…/minimums`, `…/movements` | FIFO stock age by location, minimum levels with items to replenish, movement history |

Stock never goes negative and a decided count is final; both enforced by the database.

## Sales & dispatch

| Call | What it does |
|---|---|
| `GET/POST /api/v1/sales/customers` | customers with GSTIN (checked against the state), GST state code, credit limit (empty = cash), what they owe |
| `POST /api/v1/sales/orders` | order lines with GST: CGST + SGST within the mill's state, IGST across states; `quotation: true` saves without confirming |
| `POST /api/v1/sales/orders/{id}/confirm` `{reason}` | credit check (unpaid invoices + open orders + this order); over the limit only the owner or mill manager, not the order taker, confirms with a reason. An order created over the limit is kept as a quotation |
| `POST /api/v1/sales/dispatches` | a tax invoice (`U1/26-27/00001`, ≤ 16 characters, per financial year): real vehicle number, never beyond the order or stock, rice only from a QC-released lot, e-way bill above ₹50,000 |
| `GET /api/v1/sales/dispatches/{id}/invoice` | printable invoice: seller and buyer GSTIN, HSN, tax split, e-way bill and validity, IRN |

E-way bill and e-invoice: mill setting `compliance` `{"mode": …}`. `MANUAL` (default): the e-way bill number generated on the
government portal is entered at dispatch. `TEST`: the IRN is computed as the e-invoice system does (SHA-256 of GSTIN, year, type,
number) and the e-way number simulated; invoices are marked TEST. `LIVE`: refused until GSP credentials are configured;
nothing is ever faked as filed.

## Accounts & payments

| Call | What it does |
|---|---|
| `POST /api/v1/accounts/receipts` `{plantId, customerId, amount, mode, reference}` | settles the customer's oldest invoices first; the rest stays on account and settles later invoices automatically |
| `POST /api/v1/accounts/receipts/{id}/cancel` `{reason}` | by someone other than who entered it; the invoices fall due again (or are settled from money on account) |
| `POST /api/v1/accounts/payments` `{plantId, billIds, amount, mode, reference}` | pays one seller's purchase bills, oldest first, never beyond what is due; above the mill's limit (setting `accounts.paymentApprovalInr`, default ₹1,00,000) it waits |
| `POST /api/v1/accounts/payments/{id}/decision` `{approve, reason}` | owner or mill manager, not who entered it |
| `GET …/receivables`, `…/payables`, `…/day-book?date=`, `…/tally?from=&to=` | ageing (0–30, 31–60, 61–90, 90+ days), the day's documents, Tally XML import file |

Income Tax cash limits are enforced in the service and the database: no cash receipt of ₹2,00,000 or more from one person in
a day (Sec 269ST); no cash payment above ₹10,000 a day to one payee (Sec 40A(3)) unless the payee is a farmer paid for his own
produce (Rule 6DD) — record farmers as such in parties. Bank modes need their UTR, UPI reference or cheque number.
Receipts and payments are never edited; every Tally voucher is checked to balance before export.

## Users, roles & mill settings

Roles come from the mill's own user list once it keeps one (`UserDirectory`, read on every request through the sign-in
converter): switching someone off or changing a role works on their next request, and a sign-in token claiming roles for
someone not on the list gets none. A mill that has not added users yet keeps the roles in the sign-in token, as before.

| Call | What it does |
|---|---|
| `GET/POST /api/v1/admin/users` | list; invite by email (they join at first sign-in with it). The first invitation adds the inviting owner too |
| `POST /api/v1/admin/users/{id}/roles` / `…/active` | change roles; switch off (with a reason) or on. The mill always keeps an active owner (also enforced in the database), and nobody removes their own owner role |
| `GET /api/v1/admin/settings`, `POST /api/v1/admin/settings/{group}/{key}` `{value, reason}` | the 13 settings modules read, typed and bounded (`SettingsCatalog`); loosening a control needs a reason; every change audited with before and after |
| `GET/POST /api/v1/admin/parties` | farmers, brokers, traders, suppliers, transporters (mobile and PAN checked, no duplicates); recording a farmer here is what allows cash payment for his paddy (Rule 6DD) |

## Owner's report

| Call | What it does |
|---|---|
| `GET /api/v1/reports/plants/{id}/alerts` | what needs a decision, most urgent first: receivables over 90 / 61–90 days, customers over limit, payments, counts and manual weights waiting (urgent after a day), QC holds, mass-balance exceptions, weighbridges silent for 24 hours, stock over 180 days, items below minimum |
| `GET …/daily?date=` | the day: paddy in, milled, head-rice yield, dispatched, invoiced, received, paid, cash; plus a short message to copy or send on WhatsApp |
| `GET …/lot-margins?from=&to=` | gross margin per closed milling lot: outputs at the last 90 days' selling prices against paddy at the last 90 days' landed cost (same variety if bought). A missing price or cost is named, never guessed; custody lots carry no margin. For those who see the accounts |

A weighbridge is "seen" whenever it delivers a verified signed reading (database trigger); `device_is_active` tells the
screens whether its key is revoked without exposing the key.

## CMR (custom milling for the state)

| Call | What it does |
|---|---|
| `GET/POST /api/v1/cmr/agreements` | agreements (season, agency, RAW or BOILED, allotment, outturn 50–75%, FRK ratio and tolerance, deadline); one open agreement per season, agency and rice type |
| `POST /api/v1/gate/tokens` `{…, purchaseType: "CMR", cmrAgreementId}` | a CMR truck names its open agreement (refused once the allotment is received); other trucks carry none |
| `POST /api/v1/cmr/deliveries` | a depot acknowledgement note: custody rice from a QC-released lot, FRK at the scheme ratio within tolerance, never beyond rice owed (accepted + at the depot), stock and FRK taken out |
| `POST /api/v1/cmr/deliveries/{id}/result` `{result, reason}` | the depot's result, once; a rejection (with reason) brings the rice back to stock for one re-delivery |
| `POST /api/v1/cmr/agreements/{id}/close` `{reason}` | after every result is in; a reason is needed while rice is still owed |

Paddy received = opening balance + net weight of the agreement's trucks (`cmr_received` view), so the obligation moves with the
weighbridge. CMR trucks already in the yard when V17 arrives are marked legacy and can finish.

Upgrade tests: `bash backend/db-tests/upgrade.sh [port]` applies each migration that has a `db-tests/upgrade/V<n>/` folder to
data as mills have it (before.sql) and checks the result (after.sql). Runs in CI.

## Maintenance

| Call | What it does |
|---|---|
| `GET/POST /api/v1/maintenance/…/machines` | the machine register (code, kind, line); owner or mill manager registers and retires (with a reason) |
| `POST /api/v1/maintenance/machines/{id}/readings` | hour meter reading; never backwards |
| `POST …/machines/{id}/tasks`, `GET …/plants/{id}/tasks` | upkeep due by days, by running hours, or (statutory: boiler IBR inspection, weighbridge Legal Metrology stamping) by certificate expiry; overdue and statutory first |
| `POST /api/v1/maintenance/tasks/{id}/done` | work done; running-hours work needs the meter, statutory work its certificate number and new validity |
| `POST /api/v1/maintenance/breakdowns`, `…/{id}/close` | production or maintenance staff report a stop; closed once with what was done; one open per machine |
| `GET …/plants/{id}/breakdowns?from&to` | breakdowns and per-machine MTBF, MTTR and availability (stoppages only) |

The owner's report adds statutory certificates expired or expiring within a week, upkeep overdue, and machines stopped now.

## Energy

| Call | What it does |
|---|---|
| `GET/POST /api/v1/energy/…/meters` | meters: GRID (with DISCOM consumer number and multiplying factor for HT metering), SOLAR, DG; replaced with a reason, history kept |
| `POST /api/v1/energy/meters/{id}/readings` | the cumulative register, one a day in date order, never back; diesel litres only for a generator; answers the units since the last reading |
| `GET …/plants/{id}/summary?from&to` | day by day: grid, solar, generator and diesel, paddy milled, kWh per tonne, flags (over 20% above the previous 14 days' median, power used with no milling, generator under 2.5 kWh per litre); totals with cost at the mill's tariff (energy charge, demand charge on contract demand, diesel) and solar share |

Tariff, demand charge, contract demand, diesel price and target kWh per tonne are mill settings. The dashboard's energy tile
reads the meters (`energy_day`), falling back to the older daily totals for days without meter readings. The owner's
report adds yesterday's unusual energy and grid or solar meters not read.

## Labour

| Call | What it does |
|---|---|
| `GET …/plants/{id}/roster`, `POST /api/v1/labour/workers`, `…/gangs` | permanent and casual workers (daily rate) and hamali gangs (one leader); UAN and ESI numbers checked; hiring by owner or mill manager |
| `POST /api/v1/labour/attendance` | P, H or A per worker per day; not for future days; locked once the period's wage sheet is approved |
| `POST /api/v1/labour/piece-work` | a gang's bags (unload, load, stack, other) x rate; unloading above the bags the gate recorded that day (5% leeway) needs a reason; someone in the gang must be present |
| `POST /api/v1/labour/advances` | advances, recovered from wages without taking pay below zero; cash over ₹10,000 refused (s.40A(3)) |
| `POST /api/v1/labour/wage-sheets`, `…/{id}/approve`, `…/{id}/pay` | a period's sheet: days x rate plus piece shares (by attendance; paise left over to the leader), PF and ESI when switched on, advance recovery, minimum-wage flag; approved by someone other than the preparer (a reason when anyone is below the minimum wage); paid line by line, bank needs a UTR |

PF, ESI and the minimum wage are mill settings (off or unset by default): confirm rates, ceilings and the state's minimum
wage with the mill's accountant before relying on them. Loading claims are checked against the bags dispatched that day
(sales dispatch lines and CMR depot deliveries, V25); days with a dispatch line that has no bag count are not checked.

## GST returns

| Call | What it does |
|---|---|
| `GET /api/v1/gst/returns?period=YYYY-MM` | GSTR-1 sections (B2B by invoice and rate, B2CL inter-state to unregistered above ₹1,00,000, B2CS by state and rate, exempt, HSN summary split B2B/B2C, documents issued) and the GSTR-3B outward summary, computed from the tax invoices with the invoices' own rules; checks for the accountant (invalid buyer GSTIN, place of supply differing from GSTIN state, totals not matching lines, missing invoice numbers) |
| `GET /api/v1/gst/returns/portal-json?period=` | GSTR-1 in the GST offline tool's JSON layout: import into the offline tool and check before uploading |
| `POST /api/v1/gst/filings` | record a return filed on the portal with its ARN (once per month and return); GSTR-1 refused while the report has errors; a filed GSTR-1 closes its month to new invoices (database rule) |

MillOS does not file with the GST portal and does not record input tax credit (3B table 4 is the accountant's). The
B2CL limit and the treatment of zero-rated rice as exempt should be confirmed with the mill's accountant.

## Credit and debit notes

| Call | What it does |
|---|---|
| `GET /api/v1/sales/invoices/{id}/for-note` | an invoice's lines with what issued notes already credited, debited or returned, and the credit-note deadline |
| `POST /api/v1/sales/notes` | sales asks for a note: credit (RETURN, RATE_REDUCTION, QUALITY_ALLOWANCE, OTHER) or debit (RATE_INCREASE, OTHER), with a reason printed on it; tax at the invoice's rates and split; credits never above what was invoiced, returns never above what was dispatched; credit notes until 30 November after the invoice's financial year (s.34(2)) |
| `POST /api/v1/sales/notes/{id}/decision` | owner or mill manager, never the requester, issues (numbered `<plant>/<FY>/C00001` or `D00001`) or rejects with a reason |

An issued credit note settles its own invoice first, then the customer's other open invoices oldest first; what is left
is the customer's credit and settles the next invoice. A debit note adds to its invoice. Returned goods go back into stock
at the chosen location. Notes appear in the day book, the Tally export (Credit Note / Debit Note vouchers) and GST
returns (CDNR, CDNUR, netted into B2CS, HSN and 3B). A filed GSTR-1 month takes no notes; issued notes never change (V24).

## Audit log

`GET /api/v1/audit` (newest first; `from`, `to`, `actor`, `action` prefix, `text` in record/values/reason, `beforeSeq` and
`limit` up to 500 for paging), `GET /api/v1/audit/verify` (the hash chain checked from the first entry: verified, entries,
first broken sequence) and `GET /api/v1/audit/kinds`. Read-only, for the owner and the mill's CA. The Audit log screen
has All activity and Settings history (`admin.setting.*`: before, after and reason), filters and a CSV download.

## Import from Excel

`POST /api/v1/import/{parties|customers|workers|opening-stock}?commit=false|true` with `{plantId, fileName, rows}`.
Every row is checked with the screens' rules and for duplicates (in the database and within the file); problems are
reported by spreadsheet row (header = row 1). `commit=false` previews; `commit=true` writes nothing unless every row is
clean, then all rows in one transaction, recorded in `import_batch` (V26) and the audit trail. At most 2,000 rows.
Who: parties (settings or purchase approvers), customers (sales approvers), workers (labour approvers), opening stock
(inventory approvers). The Import from Excel screen reads .xlsx (first sheet; no third-party library) and .csv, offers a
template per kind, and shows each row's problem before anything is imported.

## Platform console, demo mills and branding

`/platform/tenants` (PLATFORM_ADMIN only): the mills with their use (users, gate entries and invoices in 30 days, last
activity, whether the owner has signed in), onboarding by the owner's email (linked at first sign-in; 14-day trial;
GSTIN and state checked; optional demo data from `seed_demo_mill`, V27, platform role only, new mills only), and plan or
status changes. The console is at `/mills` in the app (`/platform` is the API's path). The platform team keeps its role
in any mill, from the sign-in, without being on that mill's user list.

`/api/v1/branding`: a mill's name on screen, one colour (it carries white text, so it must reach 4.5:1 contrast with
white) and its dashboard tiles in order; read by everyone in the mill, set by the owner, in the audit trail.

## Items, basmati grades and production plans

`/api/v1/items`: the mill's item catalogue (V28 `item_master`). `POST /api/v1/items/presets` adds a variety's standard items:
for basmati (RAW, STEAM, GOLDEN_SELLA, WHITE_SELLA) paddy, full grain, Tibar, Dubar, Mini Dubar, Super Mongra, Mongra and
Kanki with typical length bands (edit them to your buyers), bran and husk; for non-basmati head rice and broken. HSN at 4-6
digits (confirm 8-digit codes with the accountant). Presets never overwrite an item the mill has edited.

`/api/v1/production/plants/{id}/plans` and `/api/v1/production/plans`: paddy to mill by day, shift (A 06-14, B 14-22,
C 22-06 the next morning, India time) and variety, with a target head rice yield. Actuals are the milling lots of that
variety opened during the shift; a shift is MET at 95% of plan, a yield more than 2 points under target is flagged. A plan
cannot be made for a shift already over, nor changed or removed once its shift has ended (V28 trigger).

## Grades in production, grade-wise yield and the bank stock statement

A lot output may name a catalogue grade (`item` on `/outputs`): head rice takes a RICE item, broken and rejection a
BROKEN grade (Dubar, Mongra...), bran and husk a by-product; custody lots never take a grade. `GET
/api/v1/reports/plants/{id}/grade-yield?from&to`: per variety, each output item's share of the paddy milled in lots
closed in the period, reversed outputs netted off.

`GET /api/v1/accounts/plants/{id}/bank-statement?asOf=`: stock on the date valued item by item (paddy at the last 90 days'
landed cost, rice and by-products at the last 90 days' selling price, else the opening rate; items without a rate named,
not guessed); custody (CMR) stock apart; receivables up to the bank's age; sundry creditors; drawing power = stock less
margin + receivables less margin − creditors, never below zero, capped at the sanctioned limit. Margins, receivables age
and the limit are mill settings (`bank`), from the sanction letter.

## PDFs, sharing and attachments

Tax invoices and bank stock statements are made as PDFs in the browser (jsPDF, pinned) and go to the phone's share sheet
(WhatsApp) where files can be shared, or download. Attachments (`/api/v1/attachments`, V29): photos and PDFs stay on the
device that took them (IndexedDB, stored as bytes, photos shrunk to 1600 px; the browser is asked to keep the storage);
the server keeps the record: what it belongs to, title, document number, dates, amount, the SHA-256 fingerprint and the
device. Others see the record and where the file is; a copy that does not match its fingerprint is flagged. Records are
never changed or deleted, only removed with a reason. A device lost or cleared loses its files: share or download what
must be kept elsewhere.

## WhatsApp and SMS

`/api/v1/messaging` (V30): the mill's own provider account, Meta WhatsApp Cloud API (an approved template with one
variable) or MSG91 SMS (a DLT-registered template). The API key is write-only: stored encrypted with AES-256-GCM under
`MILLOS_SECRETS_KEY` (32 bytes, generated by Terraform into Secret Manager; without it keys are refused, never stored in
the clear), shown only by its last four characters. Send test, send today's summary, and the worker's scheduler
(`MESSAGING_SCHEDULER=true`) sends the daily summary once a day at the mill's time. Every message is logged, sent or
failed with the provider's reason; the log cannot be changed. Rotating the server key makes stored keys unreadable: mills
re-enter them.

## Analytics

`/api/v1/analytics/plants/{id}/trends|forecast|performance`, from data the mill already records. Trends: weekly
(Monday-Sunday, IST) arrivals, paddy cost per quintal, milled tonnes, head rice yield, dispatch value, rice selling price,
energy per tonne. Forecast: next 4 weeks of paddy arrivals by Holt's linear smoothing with an 80% range widening with
distance, none with under 8 weeks of history (it says why); paddy cover in days at the last 14 days' milling, custody paddy
excluded. Performance: closed milling lots by shift (A 06-14, B 14-22, C 22-06 by opening time) and by machine: lots,
tonnes, head rice yield, tonnes per hour.

## Final accounts

`/api/v1/ledger` (V31): management accounts per plant. The ledger is derived from MillOS's records, each a balanced
voucher: sales invoices and notes (debtors, sales, output GST), receipts and paid payments (cash or bank), purchase bills
(paddy purchases against the seller, advances adjusted and hamali recovered; brokerage payable), approved wage sheets
(wages against wages, PF and ESI payable and advances recovered), wage payments, worker advances, and valued opening
stock (against opening balances). Journal entries (balanced at commit, never changed: reverse with another entry) add
what MillOS does not record; mills add accounts 6000-9999. Trial balance, profit and loss (with the change in stock) and
balance sheet (stock valued as on the bank statement, custody excluded, unpriced items named); PDFs. Advances paid to
sellers outside MillOS show as a negative advance balance until journalled. Statutory accounts stay with the CA (Tally).

## Operations

**Upgrading a live system:** read [docs/release-modules-1-12.md](docs/release-modules-1-12.md) first. Before merging a
release with migrations, run `backend/tools/preflight-live-upgrade.sh` against production (read-only: blockers that
would halt the deploy, and the changes mills will notice). CI rehearses the upgrade from the 6c43b12 database
(`tools/live-upgrade-rehearsal.sh`) and checks the previous API still runs on the new schema (`tools/previous-api-compat.sh`).

The worker publishes database events to Pub/Sub (`OutboxRelay`, oldest first, at least once with an `eventId`) and runs the
nightly job at 02:30 IST (`NightlyOps`: next months' partitions, `ops_integrity_report()` across all mills, retention of
working data only). Backups: Cloud SQL (30 days, 7 days point-in-time) plus a nightly export to another region
(`infra/terraform/backup.tf`). `backend/tools/restore-drill.sh` proves a backup restores and is sound; CI runs it.
Recovery targets, alert actions, retention and the go-live checklist: [docs/runbook-gcp.md](docs/runbook-gcp.md).
The API refuses to start on Cloud Run with the `local` profile; `/actuator/prometheus` is for platform admins only.

## Weighbridge security

- Every weighbridge has its own key. The owner registers it once: `POST /api/v1/devices/weighbridges {"plantId": …, "code": "WB-1"}`
  returns the key exactly once; put it in the gateway's `DEVICE_KEY`. Registering again issues a new key; `POST …/{code}/revoke` stops one.
- The desk asks the gateway for the weight of one token (`GET /weight?token=…`); a stable reading comes back signed with the token,
  time and a single-use nonce. The API and the database both refuse unsigned, altered, reused, stale (over 15 min) or moved readings.
- Manual weights need a reason and are approved by the owner or mill manager (not the person who entered it) before billing.
- An owner or mill manager can cancel a load with a reason up to the tare weight; after that the paddy is in stock.
- A mill without a signing gateway yet can opt out explicitly: `tenant_setting` key `weighbridge` = `{"requireSignedReadings": false}`.

## Known limits

- The Spring Boot app now builds and runs against PostgreSQL 16; the Testcontainers integration tests (`GateFlowIT`) still need Docker to run.
- Every screen, form, message and API rule refusal is translated into ten Indian languages (`frontend/src/i18n/locales/`).
  The translations were machine-prepared: have native speakers who know mill work review them before mills use them.
- Stock, CMR and purchase pages are read views plus physical count; production, sales and accounts screens are not built yet.
