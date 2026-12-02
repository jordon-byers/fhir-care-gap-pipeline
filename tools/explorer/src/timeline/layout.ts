import type { TimelineEvent } from '../fhir/types.ts';

/** Pure layout math for the timeline: dates, ticks, row packing, clustering. */

const DAY = 86_400_000;

/** 'YYYY-MM-DD' -> UTC epoch ms. */
export const toMs = (isoDay: string): number => {
  const [y, m, d] = isoDay.split('-').map(Number);
  return Date.UTC(y ?? 1970, (m ?? 1) - 1, d ?? 1);
};

export const fmtDay = (ms: number): string =>
  new Date(ms).toLocaleDateString('en-US', { timeZone: 'UTC', year: 'numeric', month: 'short', day: 'numeric' });

/** Whole years between two dates (age at a date). */
export function ageAt(birthMs: number, atMs: number): number {
  const b = new Date(birthMs);
  const a = new Date(atMs);
  let age = a.getUTCFullYear() - b.getUTCFullYear();
  if (a.getUTCMonth() < b.getUTCMonth() || (a.getUTCMonth() === b.getUTCMonth() && a.getUTCDate() < b.getUTCDate())) age--;
  return age;
}

export interface Tick { ms: number; label: string }

/** Calendar-aligned ticks: years (1/2/5/10/20/50) or months (1/3/6) for short spans. */
export function timeTicks(fromMs: number, toMs_: number, maxTicks = 10): Tick[] {
  const spanYears = (toMs_ - fromMs) / (365.25 * DAY);
  const from = new Date(fromMs);
  const ticks: Tick[] = [];
  if (spanYears >= 3) {
    const step = [1, 2, 5, 10, 20, 50].find((s) => spanYears / s <= maxTicks) ?? 100;
    let year = Math.ceil(from.getUTCFullYear() / step) * step;
    for (let ms = Date.UTC(year, 0, 1); ms <= toMs_; ms = Date.UTC((year += step), 0, 1)) {
      if (ms >= fromMs) ticks.push({ ms, label: String(year) });
    }
    return ticks;
  }
  const spanMonths = spanYears * 12;
  const step = [1, 3, 6].find((s) => spanMonths / s <= maxTicks) ?? 12;
  let month = Math.ceil((from.getUTCFullYear() * 12 + from.getUTCMonth()) / step) * step;
  for (;;) {
    const ms = Date.UTC(Math.floor(month / 12), month % 12, 1);
    if (ms > toMs_) break;
    if (ms >= fromMs) {
      ticks.push({
        ms,
        label: new Date(ms).toLocaleDateString('en-US', { timeZone: 'UTC', month: 'short', year: 'numeric' }),
      });
    }
    month += step;
  }
  return ticks;
}

/** A drawable mark: one span event, or every point event on the same day. */
export interface Item {
  start: number;
  end: number;
  events: TimelineEvent[];
}

/** Groups point events by day so a lab panel draws as one mark, not forty. */
export function clusterByDay(events: TimelineEvent[]): Item[] {
  const byDay = new Map<string, TimelineEvent[]>();
  for (const e of events) {
    const list = byDay.get(e.start);
    if (list) list.push(e);
    else byDay.set(e.start, [e]);
  }
  return [...byDay.entries()]
    .map(([d, evs]) => ({ start: toMs(d), end: toMs(d), events: evs }))
    .sort((a, b) => a.start - b.start);
}

/**
 * Greedy interval packing: spans that overlap in time go on different rows.
 * Ongoing spans (no end) run until `openEndMs` (death or last activity).
 */
export function packSpans(events: TimelineEvent[], openEndMs: number): Item[][] {
  const items = events
    .map((e) => {
      const start = toMs(e.start);
      const end = e.end ? Math.max(toMs(e.end), start) : openEndMs;
      return { start, end, events: [e] };
    })
    .sort((a, b) => a.start - b.start || b.end - a.end);
  const rows: Item[][] = [];
  const rowEnds: number[] = [];
  for (const item of items) {
    const free = rowEnds.findIndex((end) => end + DAY < item.start);
    if (free === -1) {
      rows.push([item]);
      rowEnds.push(item.end);
    } else {
      rows[free]!.push(item);
      rowEnds[free] = item.end;
    }
  }
  return rows;
}

/** Item under x (pixels): containing span first, else nearest mark within `slop`. */
export function hitTest(items: Item[], x: (ms: number) => number, px: number, slop = 8): Item | undefined {
  let best: Item | undefined;
  let bestDist = slop + 1;
  for (const item of items) {
    const x0 = x(item.start);
    const x1 = x(item.end);
    const dist = px < x0 ? x0 - px : px > x1 ? px - x1 : 0;
    if (dist < bestDist || (dist === 0 && bestDist === 0 && x1 - x0 < x(best!.end) - x(best!.start))) {
      best = item;
      bestDist = dist;
    }
  }
  return bestDist <= slop ? best : undefined;
}
