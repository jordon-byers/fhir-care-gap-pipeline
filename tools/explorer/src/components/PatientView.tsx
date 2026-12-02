import { useEffect, useMemo, useState } from 'react';
import { getJson } from '../api.ts';
import type { EventKind, PatientHeader, PatientSummary } from '../fhir/types.ts';
import { LANES, showOnLane } from '../lanes.ts';
import { describeAge } from '../format.ts';
import { fmtDay, toMs } from '../timeline/layout.ts';
import { RecordsTable } from './RecordsTable.tsx';
import { Timeline } from './Timeline.tsx';

export function PatientView({ header }: { header: PatientHeader }) {
  const [summary, setSummary] = useState<PatientSummary | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [showFindings, setShowFindings] = useState(false);
  const [lane, setLane] = useState<EventKind>('condition');

  useEffect(() => {
    getJson<PatientSummary>(`/api/patients/${encodeURIComponent(header.id)}`).then(setSummary, (e: Error) =>
      setError(e.message),
    );
  }, [header.id]);

  const laneDef = LANES.find((l) => l.kind === lane)!;
  const laneEvents = useMemo(
    () => summary?.events.filter((e) => e.kind === lane && showOnLane(e.kind, e.category, showFindings)) ?? [],
    [summary, lane, showFindings],
  );
  const totalResources = summary ? Object.values(summary.resourceCounts).reduce((a, b) => a + b, 0) : 0;

  return (
    <article className="patient">
      <header className="patient-head">
        <h1>{header.name}</h1>
        <p className="muted">
          {header.gender} · born {fmtDay(toMs(header.birthDate))}
          {header.city ? ` in ${header.city}` : ''} · {describeAge(header)}
        </p>
        {summary && (
          <p className="muted small">
            {totalResources.toLocaleString()} FHIR resources in the bundle; {summary.events.length.toLocaleString()} dated
            clinical events shown. Claims, billing and provenance are left out.
          </p>
        )}
      </header>

      <label className="toggle">
        <input type="checkbox" checked={showFindings} onChange={(e) => setShowFindings(e.target.checked)} />
        Include social findings and situations on the Conditions lane (employment, stress, medication reviews…)
      </label>

      {error ? (
        <div className="notice" role="alert">
          {error}
        </div>
      ) : !summary ? (
        <p className="muted">Loading timeline…</p>
      ) : (
        <>
          <Timeline patient={summary} showFindings={showFindings} activeLane={lane} onLaneSelect={setLane} />
          <RecordsTable
            key={lane}
            title={laneDef.label}
            events={laneEvents}
            birthMs={toMs(header.birthDate)}
            isSpan={laneDef.shape === 'span'}
          />
        </>
      )}
    </article>
  );
}
