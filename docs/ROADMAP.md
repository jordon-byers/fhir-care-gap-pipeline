# Roadmap — Growth Workstreams

The v1 pipeline is complete (see [ARCHITECTURE.md](./ARCHITECTURE.md)). These
workstreams extend it deliberately across more of the GCP platform. Each is
scoped to be independently completable and ends with a short decision-record
note in `docs/` — additions that contradict a v1 decision get an explicit
amendment, the same way the dashboard-hosting and schema-ownership changes
were recorded.

Suggested order: W0 → W1 → W2 → W7. W6 is optional.

> **Scope note:** the ML track, GKE comparison, and Cloud Build workstreams
> that originally lived here (W3–W5) moved to a companion project — a small,
> hands-built ML system where those tools are the primary runtime rather than
> a retrofit. This repo stays the architecture/platform showcase; the
> companion is the ML depth piece.

---

## W0 — First real deployment + operations baseline

*The prerequisite for everything below.*

- [ ] Bootstrap state bucket, `terraform init/apply` on a fresh project;
      commit the generated `.terraform.lock.hcl`.
- [ ] Jib-push all three service images + dashboard image; first end-to-end
      run: Synthea → GCS → FHIR store → BigQuery → gaps → dashboard.
- [ ] Fix whatever the ANALYTICS_V2 export schema breaks in `measures/*.sql`
      (expected: column shapes/casts). Record the actual schema learnings in
      the measure SQL comments.
- [ ] Verify DetectedIssue write-back resources in the FHIR store.
- [ ] Add the missing operational pieces as they bite: Eventarc dead-letter
      topic + alert policy, uptime checks, a `docs/RUNBOOK.md` capturing every
      issue hit and how it was diagnosed (logs explorer queries, gcloud
      commands used).

**New surface:** console + gcloud fluency, real troubleshooting.

## W1 — Network hardening (VPC)

v1 runs everything on the default network with Cloud SQL on a public IP
(unreachable without IAM, but still). Replace with a real network design:

- [ ] Custom VPC + subnet in Terraform; delete reliance on `default`.
- [ ] Cloud SQL on **private IP** (private services access peering); remove
      the public IP.
- [ ] Cloud Run → Cloud SQL via **direct VPC egress** (no serverless VPC
      connector — cheaper, newer; note the trade-off).
- [ ] Firewall rules scoped to what actually talks (document each rule).
- [ ] Decision record: what changed vs v1 and why the default was acceptable
      for v1 but not beyond.

**New surface:** VPC design, private services access, egress paths.

## W2 — Serverless preprocessing (Cloud Functions)

A genuine gap in the ingest path: Synthea batches arrive as one archive, not
per-patient files.

- [ ] Cloud Functions (2nd gen) function, GCS-triggered: a `.zip`/`.tar.gz`
      landing in an `uploads/` prefix is unpacked into individual bundle
      JSONs in the watched prefix (which then flow through Eventarc →
      ingestion as usual). Reject anything that is not JSON inside.
- [ ] Terraform module + CI deploy workflow for the function.
- [ ] Decision record: when a function beats a Cloud Run service (this case)
      and when it doesn't (the v1 ingestion service — revisit the original
      Cloud Run vs Functions analysis with hands-on evidence).

**New surface:** Cloud Functions 2nd gen, event filters, function CI.

## W6 (optional) — Firestore for care-management workflow state

Gap *annotations* (assign to a care manager, snooze until date, notes) are
document-shaped, per-user, join-free — a defensible Firestore fit that
doesn't reopen the operational-store decision (which stands for the gap
records themselves).

- [ ] Firestore in Native mode; API endpoints for annotations; dashboard
      controls.
- [ ] Decision record contrasting this use with the original
      Firestore-vs-Cloud-SQL analysis.

## W7 — Prior-authorization workbench (agents in a business process)

Replaces the earlier chart-prep agent plan: same skills, aimed at a regulated
payer process. Design in [ARCHITECTURE.md §4.2](./ARCHITECTURE.md). A
simplified CMS-0057-F flow (CRD → DTR → PAS) as a bounded state machine where
an LLM pre-fills the payer questionnaire and deterministic rules decide.

**Ownership split.** The deterministic system is built with AI; the LLM step
is the owner's hands-on work (AI reviews and unblocks, doesn't write it).

**M1 — Deterministic core** *(built with AI)*
- [x] State machine with enforced transitions; CRD coverage policies;
      FHIR `Questionnaire`s; answer validation; PAS bundle built and
      validated with HAPI; mock payer adjudication; REST API.

**M2 — Validation gate + stubbed LLM** *(built with AI)*
- [x] `ValidationGate`: the pre-filler returns raw text and the runtime
      parses it strictly against a JSON Schema generated from the answer
      records, limited to that questionnaire's link ids. Unparseable output is
      rejected wholesale; parsed output gets structural, questionnaire and
      citation checks. Every failure routes to human review.
- [x] Fixture stub pre-filler (`stub-prefill` profile) with scenarios that
      mimic model failures: partial, fenced, malformed JSON, schema
      violation, hallucinated item, no evidence, timeout.
- [x] Payer questionnaires loaded into the FHIR validator, so the outgoing
      `QuestionnaireResponse` is checked against its `Questionnaire`
      independently of `AnswerValidator`.

**M3 — Run inspector in the Synthea Explorer** *(built with AI)*
- [x] Order a prior auth from a patient's page; review and confirm
      answers with each proposal's citations checked against the chart;
      see the state graph, history, validation issues, raw model output,
      outcome and PAS payloads.
- [ ] Tool calls and model spans: they don't exist until M5, and arrive
      through tracing (M4) rather than the run record.

**M4 — Tracing** *(built with AI)*
- [x] Spans per entry point and per state's work, with transitions as span
      events; OTLP export to Jaeger locally (`jaeger` profile, compose
      service); no patient data in traces. Model and tool calls nest under
      `pa.prefill` once M5 makes them through Spring AI (tested with
      simulated observations).
- [x] Trace link from each run in the run inspector.
- [x] Fixed a finding: the first PAS validation after startup took 3.5 s
      (HAPI loading profiles); the validator now warms up before the port
      opens.
- [ ] Cloud Trace export, with the service's Cloud Run deployment (which
      first needs run state in PostgreSQL). See ARCHITECTURE.md §4.2.

**M5 — The LLM step** *(hands-on)*
- [ ] Spring AI + Gemini on Vertex AI implementing `QuestionnairePrefiller`.
- [ ] Read-only FHIR tools as `@Tool` beans; patient scope enforced in the
      tool, never the prompt. Expose the same tools as an MCP server.
- [ ] Every answer cites the FHIR resources it came from.
- Tracing needs nothing extra: call the model on the request thread inside
  `prefill()` and Spring AI's spans nest under `pa.prefill`. Keep Spring
  AI's prompt and completion content out of observations (it's off by
  default), for the same reason the workflow's spans carry no patient data.

**M6 — Evals** *(harness built with AI, tuned hands-on)*
- [ ] JUnit 5 golden set from real Synthea patients, with ground truth
      computed from the chart: schema conformity, answer accuracy, citations
      that resolve, latency budget, malformed output → human review.
- [ ] Stubbed-model run in CI; live-model run opt-in. Use it to pick the
      cheapest Gemini model that passes.

**New surface:** bounded agent design, Spring AI tool calling, MCP,
human-in-the-loop design, OpenTelemetry, evals, Da Vinci CRD/DTR/PAS.

---

## Cost notes

W1 removes cost (no public IP); W2 and W6 sit in free tier. W7 bills per
token on Vertex AI: cents to dollars per eval run at Synthea scale. The
standing rule remains: stop Cloud SQL when not demoing.
