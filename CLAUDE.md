# CLAUDE.md

FHIR care gap pipeline on GCP: Synthea FHIR R4 bundles → Cloud Storage →
`ingestion-service` → Healthcare API FHIR store → streaming export →
BigQuery → measure SQL in `gap-analysis-service` → PostgreSQL gaps +
`DetectedIssue` write-back → `care-gap-api` → Angular `dashboard`.
Synthetic data only.

Read before changing anything structural: `docs/ARCHITECTURE.md` (why each
service exists), `docs/REPOSITORY_DESIGN.md` (layout, build, local dev),
`docs/ROADMAP.md` (what's next).

## Commands

Java, from the repo root:
- `mvn -B verify` — all services: unit tests (`*Test`) plus Testcontainers
  integration tests (`*IT`). Needs Docker.
- `mvn -B verify -DskipITs` — without Docker.
- `mvn -B -pl services/<name> verify` — one service.
- Where Docker Hub is blocked, pull through Google's mirror:
  `export TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX=mirror.gcr.io/library/ TESTCONTAINERS_RYUK_DISABLED=true`

Dashboard, from `dashboard/`: `npm ci`, then `npx ng build` and
`npx ng test --watch=false --browsers=ChromeHeadlessNoSandbox` (set
`CHROME_BIN` if Chrome isn't on the PATH).

Synthea Explorer, from `tools/explorer`: `npm ci`, `npm run dev` (reads
`../synthea/output/fhir`, or `$SYNTHEA_DIR`), and before committing
`npx vitest run`, `npx tsc -b`, `npm run lint`.

Terraform, from `infra/envs/dev`: `terraform fmt -recursive ../..`, then
`terraform init -backend=false && terraform validate`. Don't run
`terraform apply` — the owner applies after reviewing a plan.

Local loop: `docker compose up -d` (HAPI FHIR on :8090 standing in for the
Healthcare API, Postgres on :5433, Jaeger UI on :16686), run a service with
`mvn spring-boot:run -Dspring-boot.run.profiles=local`, feed it with
`tools/local/ingest-local.sh`.

## Invariants — don't break these

- **Idempotent under redelivery.** Eventarc and Pub/Sub deliver at least
  once, so every write is an upsert on a deterministic key: bundle POSTs are
  rewritten to PUTs with client-assigned ids, gaps use
  `INSERT … ON CONFLICT`, `DetectedIssue` ids are
  `caregap-<measure>-<patient>`. New writers follow the same rule.
- **Status codes are the retry contract.** Event handlers return 2xx for
  permanent failures (redelivery can't fix them) and non-2xx only for
  transient ones worth redelivering. Failure classification lives in the
  client classes, not the controllers.
- **The writer owns the schema.** `gap-analysis-service` holds the Flyway
  migrations; `care-gap-api` maps read-only entities with
  `ddl-auto=validate` and never migrates. A schema change is a new migration
  in `gap-analysis-service`; `CareGapApiIT` applies those same files.
- **No keys anywhere.** ADC at runtime, Cloud SQL IAM auth (no database
  passwords in GCP), Workload Identity Federation in CI. Never add service
  account keys, API keys, or passwords to code, config, or Terraform.
- **No shared library module.** Services share nothing at build time; small
  duplication (the ADC auth interceptor) is deliberate. Revisit only when a
  third consumer appears.
- **HAPI FHIR is a library here, never a server** — except as the local
  Docker stand-in.
- **Terraform doesn't own images.** Cloud Run services ignore image changes;
  CI rolls revisions.
- Measure SQL lives in `measures/` and is packaged into
  `gap-analysis-service`. `${dataset}` and `@run_date` are its only template
  points.

## How to work here

- **Small, atomic commits**, one coherent change each, pushed as you go.
  Don't batch a milestone into one commit.
- **Decision records, not silent drift.** A change that contradicts
  `ARCHITECTURE.md` or `REPOSITORY_DESIGN.md` gets an amendment written into
  that doc, like the schema-ownership and dashboard-hosting amendments.
- **Verify before calling it done.** Build and test; for runtime behavior,
  run it. Say plainly what you couldn't verify.
- **Dashboard colors** (blue = closed, orange = open, light and dark) were
  validated for color-vision deficiency; re-validate before changing them.
  Status is never shown by color alone.
- **The prior-auth LLM step is the owner's hands-on work** (W7 M5): the
  `QuestionnairePrefiller` implementation, its `@Tool` beans, the MCP server
  and the Vertex/Gemini wiring. Review, explain, and unblock — don't write it
  unless asked. The rest of `prior-auth-service` is built with AI.
- **In `prior-auth-service`, the model never decides.** Coverage and
  adjudication stay deterministic; model output goes through the validation
  gate, and failures route to human review rather than failing the run.
- Synthetic (Synthea) data only. Never add real patient data, tests
  included.
