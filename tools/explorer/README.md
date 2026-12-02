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

Synthea records social circumstances (employment, stress, medication
reviews) as Conditions; they are hidden from the Conditions lane unless you
switch them on.

## How it works

Raw Synthea bundles are large (about 270 MB for 30 patients, mostly
observations, claims and billing). `server/syntheaPlugin.ts` is a Vite
dev-server plugin that parses each bundle once with `src/fhir/summarize.ts`
and serves compact summaries:

- `GET /api/patients`: one header per patient (list and overview)
- `GET /api/patients/:id`: that patient's dated clinical events

The browser never loads raw FHIR. The summarizer and the timeline layout math
(`src/timeline/layout.ts`) are pure functions with unit tests.

```bash
npx vitest run     # unit tests
npx tsc -b         # type-check
npm run lint
```
