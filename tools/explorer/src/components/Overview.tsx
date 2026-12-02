import { useMemo, useState } from 'react';
import type { PatientHeader } from '../fhir/types.ts';
import { ageAt, toMs } from '../timeline/layout.ts';

interface Props {
  patients: PatientHeader[];
  activeDisorder: string | null;
  onPickDisorder: (disorder: string | null) => void;
}

const CHART_W = 600;
const CHART_H = 200;
const BASE = 170; // baseline y; labels sit below it
const BAR_GAP = 6;

/** Bar path with only the data end (top) rounded, anchored square to the baseline. */
function barPath(x: number, y: number, w: number, h: number, r = 4): string {
  const rr = Math.min(r, h, w / 2);
  return `M${x},${y + h}V${y + rr}Q${x},${y} ${x + rr},${y}H${x + w - rr}Q${x + w},${y} ${x + w},${y + rr}V${y + h}Z`;
}

export function Overview({ patients, activeDisorder, onPickDisorder }: Props) {
  const [hoverBin, setHoverBin] = useState<number | null>(null);

  const stats = useMemo(() => {
    const living = patients.filter((p) => !p.deceasedDate);
    const bins = Array.from({ length: 10 }, (_, i) => ({ label: i === 9 ? '90+' : `${i * 10}s`, count: 0 }));
    for (const p of living) {
      const age = ageAt(toMs(p.birthDate), toMs(p.lastActivity));
      bins[Math.min(9, Math.max(0, Math.floor(age / 10)))]!.count++;
    }
    const freq = new Map<string, number>();
    for (const p of patients) for (const d of p.disorders) freq.set(d, (freq.get(d) ?? 0) + 1);
    const disorders = [...freq.entries()]
      .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
      .slice(0, 15);
    const events = patients.reduce((n, p) => n + Object.values(p.counts).reduce((a, b) => a + b, 0), 0);
    return {
      living: living.length,
      deceased: patients.length - living.length,
      female: patients.filter((p) => p.gender === 'female').length,
      male: patients.filter((p) => p.gender === 'male').length,
      events,
      bins,
      disorders,
    };
  }, [patients]);

  const maxBin = Math.max(1, ...stats.bins.map((b) => b.count));
  const slot = CHART_W / stats.bins.length;
  const topCount = stats.disorders[0]?.[1] ?? 1;

  return (
    <div className="overview">
      <h1>Population</h1>
      <div className="tiles">
        <Tile label="Patients" value={patients.length} />
        <Tile label="Living" value={stats.living} />
        <Tile label="Deceased" value={stats.deceased} />
        <Tile label="Female · male" value={`${stats.female} · ${stats.male}`} />
        <Tile label="Clinical events" value={stats.events.toLocaleString()} />
      </div>

      <section className="panel">
        <h2>Age of living patients</h2>
        <svg
          className="age-chart"
          viewBox={`0 0 ${CHART_W} ${CHART_H}`}
          role="img"
          aria-label={stats.bins.map((b) => `${b.label}: ${b.count}`).join(', ')}
          onPointerLeave={() => setHoverBin(null)}
        >
          <line x1={0} x2={CHART_W} y1={BASE} y2={BASE} className="baseline" />
          {stats.bins.map((bin, i) => {
            const h = (bin.count / maxBin) * (BASE - 24);
            const x = i * slot + BAR_GAP / 2;
            const w = slot - BAR_GAP;
            return (
              <g key={bin.label} onPointerEnter={() => setHoverBin(i)}>
                {/* hit target spans the full column, bigger than the bar */}
                <rect x={i * slot} y={0} width={slot} height={CHART_H} fill="transparent" />
                {bin.count > 0 && (
                  <path d={barPath(x, BASE - h, w, h)} className={hoverBin === i ? 'bar bar-hover' : 'bar'} />
                )}
                <text x={x + w / 2} y={BASE - h - 6} className="bar-value">
                  {bin.count}
                </text>
                <text x={x + w / 2} y={BASE + 18} className="bar-label">
                  {bin.label}
                </text>
              </g>
            );
          })}
        </svg>
      </section>

      <section className="panel">
        <h2>Most common disorders</h2>
        <p className="muted small">Share of all patients with the disorder ever recorded. Click one to list those patients.</p>
        <ol className="disorder-bars">
          {stats.disorders.map(([name, count]) => (
            <li key={name}>
              <button
                className={name === activeDisorder ? 'active' : ''}
                aria-pressed={name === activeDisorder}
                onClick={() => onPickDisorder(name === activeDisorder ? null : name)}
              >
                <span className="db-label" title={name}>
                  {name}
                </span>
                <span className="db-track">
                  <span className="db-fill" style={{ width: `${(count / topCount) * 100}%` }} />
                </span>
                <span className="db-value">
                  {count} · {Math.round((count / patients.length) * 100)}%
                </span>
              </button>
            </li>
          ))}
        </ol>
      </section>
    </div>
  );
}

function Tile({ label, value }: { label: string; value: number | string }) {
  return (
    <div className="tile">
      <div className="tile-value">{value}</div>
      <div className="tile-label">{label}</div>
    </div>
  );
}
