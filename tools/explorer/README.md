# Synthea Explorer

A local, visual way to browse the synthetic patients `tools/synthea/generate.sh`
produces: a population overview and a zoomable lifetime timeline for each
patient. Synthetic data only, and it never leaves your machine.

```bash
./tools/synthea/generate.sh 30 Massachusetts   # if you have no output yet
cd tools/explorer
npm ci
npm run dev                                    # http://localhost:5173
```

It reads `../synthea/output/fhir` by default; point it elsewhere with
`SYNTHEA_DIR=/path/to/fhir npm run dev`. Restart the dev server after
generating new data.

## What you get

- **Population:** patient counts, age distribution of living patients, and the
  most common disorders. Click a disorder to filter the patient list to the
  people who have it.
- **Patient timeline:** six lanes (encounters, conditions, medications,
  procedures, immunizations, labs and vitals). Scroll to zoom, drag to pan,
  hover for the records on that day. The axis shows the calendar year and the
  patient's age.
- **Records table:** click a lane name to list every record in it, newest
  first, with a text filter.

- **Prior auth:** order a service for the patient and inspect the run
  through the prior-auth workbench (`services/prior-auth-service`). See
  below.

Synthea records social circumstances (employment, stress, medication
reviews) as Conditions; they are hidden from the Conditions lane unless you
switch them on.

## Prior-auth run inspector

The **Prior auth** tab on a patient talks to `prior-auth-service` through
the dev server's proxy (`/api/prior-auth`, target `$PRIOR_AUTH_URL`,
default `http://localhost:8085`). Start the service first, from the repo
root:

```bash
mvn -B -pl services/prior-auth-service spring-boot:run \
  -Dspring-boot.run.profiles=stub-prefill   # optional: the fixture model stub
```

Order a service and the run executes up to clinician review. The inspector
shows:

- the state graph with the path the run took (who acts in each state is
  written on the node: rules, model, clinician, outcome);
- the timestamped history, the coverage (CRD) card, and the pre-filler's
  output exactly as returned;
- the review form: each proposed answer with the model's rationale and
  citations, each citation checked against this patient's records, and the
  validation gate's issues. Kept proposals are submitted with their
  citations; edited ones without;
- after confirming: proposed vs confirmed answers, the payer's decision with
  its rule-based reasons, and the PAS request bundle and `ClaimResponse`;
- a **Traces in Jaeger** link to both of the run's traces (start and
  review). Run `docker compose up -d jaeger` from the repo root and add the
  `jaeger` profile to the service
  (`-Dspring-boot.run.profiles=stub-prefill,jaeger`); point the link
  elsewhere with `VITE_JAEGER_URL`.

With `stub-prefill`, a "stub model behaviour" picker replays the model
failures the gate must catch (malformed JSON, schema violations, invented
questions, missing citations, timeouts). The stub cites fixed `stub-` ids
that no patient has, so its citations show as not in the record; the real
pre-filler (W7 M5) cites the patient's own resources, whose Synthea ids are
the ones the explorer and the FHIR store both use. Runs live in the
service's memory and disappear when it restarts.

## How it works

Raw Synthea bundles are large (about 270 MB for 30 patients, mostly
observations, claims and billing). `server/syntheaPlugin.ts` is a Vite
dev-server plugin that parses each bundle once with `src/fhir/summarize.ts`
and serves compact summaries:

- `GET /api/patients`: one header per patient (list and overview)
- `GET /api/patients/:id`: that patient's dated clinical events

The browser never loads raw FHIR. The summarizer, the timeline layout math
(`src/timeline/layout.ts`) and the run inspector's logic
(`src/priorAuth/model.ts`: graph layout, review form, citations) are pure
functions with unit tests.

```bash
npx vitest run     # unit tests
npx tsc -b         # type-check
npm run lint
```
