# Architecture and decisions

```
 Mill (edge)                               Google Cloud (asia-south1)
 ┌───────────────────────┐   HTTPS   ┌──────────────┐   ┌───────────────────────────┐
 │ Weighbridge indicator │──TCP──┐   │ Cloud Armor  │   │ Cloud Run: millos-api      │
 │ Desk tablets (PWA)    │       ▼   │ + HTTPS LB   │──▶│  Spring Boot, stateless    │
 │ Printers / camera     │  Edge gateway ─────────────▶ │  JWT (Identity Platform)   │
 └───────────────────────┘  outbox (fsync)             │  tenant from token only    │
                                                       └────────────┬──────────────┘
                                                                    │ IAM DB auth, private IP
                            ┌───────────────────────────────────────▼──────────────┐
                            │ Cloud SQL PostgreSQL 16 (regional HA, PITR)           │
                            │  RLS on every tenant table · append-only facts       │
                            │  hash-chained audit · transactional outbox           │
                            └───────────────────────────────────────┬──────────────┘
                                         Cloud Run: millos-worker   │ outbox relay
                                                                    ▼
                                  Pub/Sub millos-events ──▶ BigQuery (analytics, AI training)
                                                       └──▶ notifications (WhatsApp/SMS/email), DLQ
                                  Vertex AI endpoints ◀── PredictionPort (rules model today)
```

## Decisions

1. **Modular monolith, not microservices.** One Spring Boot artifact deployed as two Cloud Run services (api, worker). Rice-mill transactions span gate, stock, purchase and audit; one database transaction keeps them consistent. Modules are packages with clear seams and can be split later along the outbox events.
2. **Shared database, row-level security per tenant.** Every tenant table has `tenant_id`, forced RLS and a `tenant_isolation` policy; the API role cannot bypass it. The tenant comes only from the verified JWT. A missing tenant returns no rows (fail closed). Cross-tenant work (platform admin, outbox) uses a separate role with an explicit policy, not BYPASSRLS, so it works with Cloud SQL IAM users.
3. **Business rules in a framework-free domain module.** Every rule is unit-tested without Spring or a database and is reused by the edge gateway.
4. **Facts are append-only.** Weighments, gate events, stock ledger and audit cannot be updated or deleted (DB triggers). Corrections are new entries with reasons. Book stock is a view over the ledger.
5. **Tamper-evident audit in the database.** SHA-256 chain per tenant with an advisory lock; `audit_verify` reports the first broken entry.
6. **Transactional outbox → Pub/Sub → BigQuery.** Triggers write events in the same transaction as the change; the worker relays with `SKIP LOCKED`; consumers de-duplicate on event id.
7. **Offline-first at the edge via commands, not database replication.** The gateway journals commands with fsync; the server applies each `deviceId:sequence` once (`sync_receipt`).
8. **AI behind a port.** Features and predictions are stored with model versions and feedback; the rules model runs today and Vertex AI endpoints plug in by configuration.
9. **Monthly partitions for high-volume facts.** `gate_event` and `stock_ledger` are range-partitioned by time (default partition now; a scheduled job adds monthly partitions).
10. **Connection pools sized from measurement.** Throughput saturated at about 8 concurrent transactions on 2 database vCPUs; pools are 8 per API instance and the DB tier is 4 vCPU.

## Frontend

`frontend/` is a React 19 + TypeScript single-page app built with Vite. It is a pure client of the REST API under `/api/v1`
and holds no business rules beyond deciding what to *show* (`src/lib/access.ts` mirrors `AccessPolicy`; the API stays the authority).

- Data: TanStack Query, one query key per resource, invalidated after each gate action.
- Offline desks: `src/offline/queue.ts` stores commands in localStorage with an `Idempotency-Key` of `deviceId:seq`; the API's
  `sync_claim` makes replays safe. Weighments go through this queue.
- Weighbridge: the desk polls the edge gateway (`GET /weight`, every 500 ms). Capture unlocks only on a stable, positive reading.
- Auth: production uses Google Identity Platform tokens carrying `millos_tenant` / `millos_roles`; the `local` profile issues
  equivalent HS256 tokens from `/dev/login`.
- Hosting on GCP: `npm run build` → static files in `dist/`, served from Cloud Storage behind the same HTTPS load balancer as the
  API (path `/api/*` → Cloud Run, everything else → the bucket, SPA fallback to `index.html`). Same origin, so no CORS.
