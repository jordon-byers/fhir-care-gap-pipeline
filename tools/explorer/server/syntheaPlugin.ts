import { readdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import type { Connect, Plugin } from 'vite';
import { summarizeBundle } from '../src/fhir/summarize.ts';
import type { PatientHeader, PatientSummary } from '../src/fhir/types.ts';

/*
 * Serves Synthea output to the explorer during `vite dev`:
 *   GET /api/patients      -> PatientHeader[]  (list + population overview)
 *   GET /api/patients/:id  -> PatientSummary   (one patient's timeline)
 *
 * Raw Synthea bundles are large (hundreds of MB for a few dozen patients),
 * so they are parsed once, server-side, and only compact summaries are kept.
 * Directory: $SYNTHEA_DIR, defaulting to ../synthea/output/fhir — where
 * tools/synthea/generate.sh writes.
 */

interface Loaded {
  dir: string;
  headers: PatientHeader[];
  byId: Map<string, PatientSummary>;
  skipped: string[];
}

async function loadDirectory(dir: string): Promise<Loaded> {
  const files = (await readdir(dir)).filter((f) => f.endsWith('.json')).sort();
  const byId = new Map<string, PatientSummary>();
  const skipped: string[] = [];
  // Sequential on purpose: parsing one multi-MB bundle at a time keeps peak
  // memory bounded to a single raw bundle.
  for (const file of files) {
    try {
      const summary = summarizeBundle(JSON.parse(await readFile(path.join(dir, file), 'utf8')));
      if (summary) byId.set(summary.id, summary);
      else skipped.push(file); // hospital/practitioner directories have no Patient
    } catch (error) {
      skipped.push(`${file} (${(error as Error).message})`);
    }
  }
  const headers = [...byId.values()]
    .map(({ events: _events, resourceCounts: _counts, ...header }) => header)
    .sort((a, b) => a.name.localeCompare(b.name));
  return { dir, headers, byId, skipped };
}

function sendJson(res: Parameters<Connect.NextHandleFunction>[1], status: number, body: unknown) {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json');
  res.end(JSON.stringify(body));
}

export function syntheaPlugin(): Plugin {
  let loading: Promise<Loaded> | undefined;

  const middleware = (root: string): Connect.NextHandleFunction => {
    const dir = path.resolve(process.env.SYNTHEA_DIR ?? path.join(root, '../synthea/output/fhir'));
    loading ??= loadDirectory(dir).then((loaded) => {
      console.log(
        `[synthea] ${loaded.headers.length} patients from ${loaded.dir}` +
          (loaded.skipped.length ? ` (skipped ${loaded.skipped.length} non-patient files)` : ''),
      );
      return loaded;
    });

    return (req, res, next) => {
      const url = req.url ?? '';
      if (!url.startsWith('/api/patients')) return next();
      loading!
        .then((data) => {
          const id = decodeURIComponent(url.slice('/api/patients/'.length).split('?')[0] ?? '');
          if (url === '/api/patients' || url.startsWith('/api/patients?')) return sendJson(res, 200, data.headers);
          const patient = data.byId.get(id);
          return patient ? sendJson(res, 200, patient) : sendJson(res, 404, { error: `No patient ${id}` });
        })
        .catch((error: NodeJS.ErrnoException) =>
          sendJson(res, error.code === 'ENOENT' ? 404 : 500, {
            error:
              error.code === 'ENOENT'
                ? `No Synthea output at ${dir}. Run tools/synthea/generate.sh (then restart the dev server), or set SYNTHEA_DIR.`
                : error.message,
          }),
        );
    };
  };

  return {
    name: 'synthea-data',
    configureServer(server) {
      server.middlewares.use(middleware(server.config.root));
    },
    configurePreviewServer(server) {
      server.middlewares.use(middleware(server.config.root));
    },
  };
}
