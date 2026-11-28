# Research synthesis: commercial review of MillOS v8

Source: the product and commercial review shared on 28 Nov 2026 (46 sections), plus the v8 prototype and the earlier pain-point map. Live web research was not available in this session, so the review's market figures (competitor pricing of about ₹15k–₹72k per year, Telangana mill counts, CMR default reporting) are carried as the reviewer's claims, not independently verified.

## Headline

The review agrees the product's breadth is ahead of the market and that the gap is production readiness, not features. Readiness was scored Demo 9/10, Pilot 7.5/10, Production 6.5–7/10. The lowest scores were offline operation (4/10), hardware integration (5/10) and implementation/migration (5/10). This build targets exactly those gaps first.

## Themes

| # | Theme | Evidence in the review | What it means for engineering |
|---|---|---|---|
| 1 | Physical movement is the moat | "built around the actual physical movement of rice"; gate and loss control called the strongest selling points | Model weight, quality, stock and money as linked, append-only facts; never let a figure exist without its source event |
| 2 | Production readiness before features | P0 list: offline, real weighbridge, printers, audit, tenant isolation, backup, recovery | Edge gateway with durable outbox; DB-enforced isolation; immutable audit; HA database with PITR |
| 3 | Control, not recording | "Existing software records your mill. Our platform controls your mill." | Every check is a hard rule with a reason trail: stable-only weights, reject limits, mass-balance and variance exceptions |
| 4 | CMR is a regional wedge | Control-tower example: 4,820 MT, 66 MT projected shortfall | CMR engine with pace, shortfall and risk; state-configurable agreement rules (JSON per agreement) |
| 5 | Make it easy to buy | Migration wizard, Tally coexistence, WhatsApp, per-mill pricing | Outbox events drive notifications; plans priced per mill; onboarding API; Excel import is next |
| 6 | AI later, data first | "First create excellent data" | Feature snapshots, predictions with model version and feedback, events to BigQuery; rules model now, Vertex AI later behind one interface |

## Where I agree, and where I'd adjust

- **Agree:** per-mill pricing (Start ₹36k, Control ₹72k, Enterprise from ₹1.5L) is seeded in the `plan` table; hardware and implementation stay separate.
- **Agree:** roles plus permissions instead of six fixed desks. Implemented as 13 roles × 15 modules × 6 actions, with consent-gated support access.
- **Adjust:** the review suggests a full local database at each mill. A durable command outbox on the edge gateway gives the same continuity (desks keep capturing; the cloud applies each command exactly once) with far less to operate. A local read cache can be added if mills need offline lookups.
- **Adjust:** the review's "role + permission" and "tenant isolation" are enforced twice here, in the API and in PostgreSQL row-level security, so a code bug cannot leak another mill's data.

## Priority map (review's P0–P3) and status in this build

| Priority | Item | Status |
|---|---|---|
| P0 | Offline / local-first | Edge durable outbox + idempotent sync API (tested) |
| P0 | Real weighbridge connector | Frame parser + stability detector (tested); TCP reader glue (untested) |
| P0 | Printer integration | Not started (edge) |
| P0 | Reliable audit trail | DB hash chain, tamper detection (tested) |
| P0 | Tenant isolation | RLS forced on every table, platform policy (tested, mutation-checked) |
| P0 | Backup / restore | Cloud SQL HA + 7-day PITR + 30 backups (Terraform) |
| P0 | Error / recovery | Optimistic locking, problem responses, outbox at-least-once, DLQ |
| P1 | Mass balance, yield | Engine (tested) |
| P1 | Lot genealogy | Engine (tested) + `lot_link` table |
| P1 | Stock reconciliation | Engine + count API (engine tested) |
| P1 | Effective paddy cost | Engine (tested) |
| P1 | Customer profitability | Not started |
| P1 | CMR control tower | Engine + API (engine tested) |
| P1 | FRK genealogy | Blend check (tested); batch genealogy not started |
| P2 | Excel migration, Tally, WhatsApp, owner daily summary, training mode, support console | Not started; event stream and notification subscription are in place |
| P3 | Anomaly, yield, CMR risk, maintenance prediction | AI seam + CMR risk via rules model; data pipeline to BigQuery in Terraform |
