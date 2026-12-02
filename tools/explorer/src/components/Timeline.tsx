import { useEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import type { EventKind, PatientSummary } from '../fhir/types.ts';
import { LANES, showOnLane, type LaneDef } from '../lanes.ts';
import { ageAt, clusterByDay, fmtDay, hitTest, packSpans, timeTicks, toMs, type Item } from '../timeline/layout.ts';

const DAY = 86_400_000;
const GUTTER = 150; // lane labels
const RIGHT_PAD = 16;
const TOP_PAD = 24; // room for the birth/death labels
const AXIS_H = 44;
const POINT_ROW = 20;
const SPAN_ROW = 11;
const LANE_GAP = 12;
const MIN_SPAN = 45 * DAY;

interface Row { lane: LaneDef; items: Item[]; y: number; h: number }
interface LaneBlock { lane: LaneDef; y: number; h: number; count: number }
interface Hover { item: Item; lane: LaneDef; rowY: number; px: number; py: number }

/** Keeps a view window inside the patient's life and above the minimum zoom span. */
function clampDomain([a, b]: [number, number], full: [number, number]): [number, number] {
  const span = Math.min(Math.max(b - a, MIN_SPAN), full[1] - full[0]);
  const start = Math.min(Math.max(a, full[0]), full[1] - span);
  return [start, start + span];
}

interface Props {
  patient: PatientSummary;
  showFindings: boolean;
  activeLane: EventKind;
  onLaneSelect: (kind: EventKind) => void;
}

export function Timeline({ patient, showFindings, activeLane, onLaneSelect }: Props) {
  const wrapRef = useRef<HTMLDivElement>(null);
  const svgRef = useRef<SVGSVGElement>(null);
  // Drag origin is read only in event handlers; `dragging` drives rendering.
  const drag = useRef<{ px: number; domain: [number, number] } | null>(null);
  const [dragging, setDragging] = useState(false);
  const [width, setWidth] = useState(900);
  const [hover, setHover] = useState<Hover | null>(null);
  const [cursor, setCursor] = useState<number | null>(null);

  const birthMs = toMs(patient.birthDate);
  const lastMs = toMs(patient.lastActivity);
  const deathMs = patient.deceasedDate ? toMs(patient.deceasedDate) : undefined;
  const full = useMemo<[number, number]>(() => {
    const pad = Math.max((lastMs - birthMs) * 0.02, 60 * DAY);
    return [birthMs - pad, lastMs + pad];
  }, [birthMs, lastMs]);
  const [domain, setDomain] = useState<[number, number]>(full);

  useEffect(() => {
    const el = wrapRef.current;
    if (!el) return;
    const observer = new ResizeObserver(([entry]) => {
      if (entry) setWidth(Math.max(520, entry.contentRect.width));
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const plotW = width - GUTTER - RIGHT_PAD;
  const [d0, d1] = domain;
  const x = (ms: number) => GUTTER + ((ms - d0) / (d1 - d0)) * plotW;

  const clamp = (d: [number, number]) => clampDomain(d, full);

  // Wheel zoom needs a non-passive native listener to stop the page scrolling.
  useEffect(() => {
    const svg = svgRef.current;
    if (!svg) return;
    const onWheel = (e: WheelEvent) => {
      e.preventDefault();
      const px = e.clientX - svg.getBoundingClientRect().left;
      setDomain(([a, b]) => {
        const at = a + ((Math.min(Math.max(px, GUTTER), GUTTER + plotW) - GUTTER) / plotW) * (b - a);
        const k = Math.exp(e.deltaY * 0.0015);
        return clampDomain([at - (at - a) * k, at + (b - at) * k], full);
      });
    };
    svg.addEventListener('wheel', onWheel, { passive: false });
    return () => svg.removeEventListener('wheel', onWheel);
  }, [plotW, full]);

  const { rows, blocks, height } = useMemo(() => {
    const rows: Row[] = [];
    const blocks: LaneBlock[] = [];
    let y = TOP_PAD;
    for (const lane of LANES) {
      const events = patient.events.filter((e) => e.kind === lane.kind && showOnLane(e.kind, e.category, showFindings));
      const top = y;
      if (lane.shape === 'span') {
        const packed = packSpans(events, deathMs ?? lastMs);
        packed.forEach((items, i) => rows.push({ lane, items, y: top + i * SPAN_ROW, h: SPAN_ROW }));
        y += Math.max(packed.length * SPAN_ROW, POINT_ROW);
      } else {
        rows.push({ lane, items: clusterByDay(events), y: top, h: POINT_ROW });
        y += POINT_ROW;
      }
      blocks.push({ lane, y: top, h: y - top, count: events.length });
      y += LANE_GAP;
    }
    return { rows, blocks, height: y + AXIS_H };
  }, [patient, showFindings, deathMs, lastMs]);

  const plotBottom = height - AXIS_H;
  const ticks = timeTicks(d0, d1, Math.max(3, Math.floor(plotW / 95)));

  const locate = (e: ReactPointerEvent<SVGSVGElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    return { px: e.clientX - rect.left, py: e.clientY - rect.top };
  };

  const onPointerMove = (e: ReactPointerEvent<SVGSVGElement>) => {
    const { px, py } = locate(e);
    if (drag.current) {
      const [a, b] = drag.current.domain;
      const shift = ((px - drag.current.px) / plotW) * (b - a);
      setDomain(clamp([a - shift, b - shift]));
      return;
    }
    if (px < GUTTER || px > GUTTER + plotW || py > plotBottom) {
      setHover(null);
      setCursor(null);
      return;
    }
    setCursor(px);
    const row = rows.find((r) => py >= r.y && py < r.y + r.h);
    const item = row ? hitTest(row.items, x, px) : undefined;
    setHover(item && row ? { item, lane: row.lane, rowY: row.y, px, py } : null);
  };

  const onPointerDown = (e: ReactPointerEvent<SVGSVGElement>) => {
    const { px } = locate(e);
    if (px < GUTTER) return;
    drag.current = { px, domain };
    setDragging(true);
    setHover(null);
    e.currentTarget.setPointerCapture(e.pointerId);
  };

  const endDrag = () => {
    drag.current = null;
    setDragging(false);
  };

  const zoomToYears = (years: number | null) => {
    if (years === null) return setDomain(full);
    const end = (deathMs ?? lastMs) + 30 * DAY;
    setDomain(clamp([end - years * 365.25 * DAY, end]));
  };

  return (
    <div className="timeline" ref={wrapRef}>
      <div className="timeline-controls">
        <div className="segmented" role="group" aria-label="Zoom">
          <button onClick={() => zoomToYears(null)}>Whole life</button>
          <button onClick={() => zoomToYears(10)}>Last 10 years</button>
          <button onClick={() => zoomToYears(2)}>Last 2 years</button>
        </div>
        <span className="muted small">Scroll to zoom · drag to pan · hover for details · click a lane name to list its records</span>
      </div>

      <svg
        ref={svgRef}
        width={width}
        height={height}
        className={dragging ? 'dragging' : ''}
        onPointerMove={onPointerMove}
        onPointerDown={onPointerDown}
        onPointerUp={endDrag}
        onPointerCancel={endDrag}
        onPointerLeave={() => {
          setHover(null);
          setCursor(null);
        }}
      >
        <defs>
          <clipPath id="plot-clip">
            <rect x={GUTTER} y={0} width={plotW} height={height} />
          </clipPath>
        </defs>

        {/* recessive grid */}
        {ticks.map((t) => (
          <line key={t.ms} x1={x(t.ms)} x2={x(t.ms)} y1={TOP_PAD - 6} y2={plotBottom} className="grid" />
        ))}

        {/* lane labels and separators */}
        {blocks.map((b) => (
          <g key={b.lane.kind} className="lane-label" onClick={() => onLaneSelect(b.lane.kind)}>
            <rect x={0} y={b.y - 4} width={GUTTER - 10} height={Math.max(b.h, POINT_ROW) + 4} fill="transparent" />
            {b.lane.kind === activeLane && <rect x={0} y={b.y + 2} width={3} height={14} rx={1.5} className="lane-active" />}
            <rect x={10} y={b.y + 5} width={8} height={8} rx={2} fill={b.lane.color} />
            <text x={24} y={b.y + 13} className={b.lane.kind === activeLane ? 'active' : ''}>
              {b.lane.label} <tspan className="count">{b.count.toLocaleString()}</tspan>
            </text>
            <line x1={0} x2={width} y1={b.y + b.h + LANE_GAP / 2} y2={b.y + b.h + LANE_GAP / 2} className="separator" />
          </g>
        ))}

        {/* marks */}
        <g clipPath="url(#plot-clip)">
          {rows.map((row, ri) => (
            <g key={ri} fill={row.lane.color} className={`marks marks-${row.lane.kind}`}>
              {row.items.map((item, ii) => {
                const x0 = x(item.start);
                const x1 = x(item.end);
                if (x1 < GUTTER - 4 || x0 > GUTTER + plotW + 4) return null;
                return row.lane.shape === 'span' ? (
                  <rect key={ii} x={x0} y={row.y + 1.5} width={Math.max(3, x1 - x0)} height={SPAN_ROW - 3} rx={2} />
                ) : (
                  <rect key={ii} x={x0 - 1.5} y={row.y + 3} width={3} height={POINT_ROW - 6} rx={1.5} />
                );
              })}
            </g>
          ))}

          {/* hovered mark: 2px surface gap + ink outline */}
          {hover &&
            (hover.lane.shape === 'span' ? (
              <rect
                x={x(hover.item.start) - 2}
                y={hover.rowY - 0.5}
                width={Math.max(3, x(hover.item.end) - x(hover.item.start)) + 4}
                height={SPAN_ROW + 1}
                rx={3}
                className="hover-ring"
              />
            ) : (
              <rect x={x(hover.item.start) - 3.5} y={hover.rowY + 1} width={7} height={POINT_ROW - 2} rx={3} className="hover-ring" />
            ))}

          {/* birth and death */}
          <line x1={x(birthMs)} x2={x(birthMs)} y1={TOP_PAD - 10} y2={plotBottom} className="life-line" />
          <text x={x(birthMs) + 4} y={TOP_PAD - 12} className="life-label">
            Born {patient.birthDate.slice(0, 4)}
          </text>
          {deathMs !== undefined && (
            <>
              <line x1={x(deathMs)} x2={x(deathMs)} y1={TOP_PAD - 10} y2={plotBottom} className="life-line death" />
              <text x={x(deathMs) - 4} y={TOP_PAD - 12} className="life-label" textAnchor="end">
                Died {patient.deceasedDate!.slice(0, 4)}
              </text>
            </>
          )}

          {/* crosshair */}
          {cursor !== null && !dragging && (
            <line x1={cursor} x2={cursor} y1={TOP_PAD - 6} y2={plotBottom} className="crosshair" />
          )}
        </g>

        {/* axis: calendar year above, the patient's age below */}
        <line x1={GUTTER} x2={GUTTER + plotW} y1={plotBottom} y2={plotBottom} className="axis" />
        {ticks.map((t) => (
          <g key={t.ms} className="tick">
            <text x={x(t.ms)} y={plotBottom + 16}>
              {t.label}
            </text>
            {t.ms >= birthMs && (
              <text x={x(t.ms)} y={plotBottom + 31} className="age">
                age {ageAt(birthMs, t.ms)}
              </text>
            )}
          </g>
        ))}
        {cursor !== null && !dragging && (
          <g className="cursor-date">
            <rect x={cursor - 48} y={plotBottom + 3} width={96} height={18} rx={4} />
            <text x={cursor} y={plotBottom + 16}>
              {fmtDay(d0 + ((cursor - GUTTER) / plotW) * (d1 - d0))}
            </text>
          </g>
        )}
      </svg>

      {hover && !dragging && <Tooltip hover={hover} birthMs={birthMs} width={width} />}
    </div>
  );
}

function Tooltip({ hover, birthMs, width }: { hover: Hover; birthMs: number; width: number }) {
  const { item, lane } = hover;
  const first = item.events[0]!;
  const isSpan = lane.shape === 'span';
  const when = isSpan
    ? `${fmtDay(item.start)} – ${first.end ? fmtDay(toMs(first.end)) : 'ongoing'}`
    : fmtDay(item.start);
  const shown = item.events.slice(0, 8);
  return (
    <div className="tooltip" style={{ left: Math.min(hover.px + 14, width - 330), top: hover.py + 16 }} role="status">
      <div className="tt-head">
        <i style={{ background: lane.color }} />
        {lane.label}
        {item.events.length > 1 && <span className="muted"> · {item.events.length} records</span>}
      </div>
      <div className="tt-when">
        {when} · age {ageAt(birthMs, item.start)}
      </div>
      <ul>
        {shown.map((e, i) => (
          <li key={i}>
            {e.display}
            {e.value && <span className="tt-value"> {e.value}</span>}
            {lane.kind === 'encounter' && e.category && <span className="muted"> ({e.category})</span>}
            {lane.kind === 'condition' && e.category && e.category !== 'disorder' && (
              <span className="muted"> ({e.category})</span>
            )}
          </li>
        ))}
      </ul>
      {item.events.length > shown.length && <div className="muted small">+{item.events.length - shown.length} more</div>}
    </div>
  );
}
