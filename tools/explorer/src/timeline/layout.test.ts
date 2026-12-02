import { describe, expect, it } from 'vitest';
import type { TimelineEvent } from '../fhir/types.ts';
import { ageAt, clusterByDay, hitTest, packSpans, timeTicks, toMs } from './layout.ts';

const ev = (start: string, end?: string, display = 'x'): TimelineEvent => ({ kind: 'condition', start, end, display });

describe('timeTicks', () => {
  it('uses decade ticks across a lifetime', () => {
    const ticks = timeTicks(toMs('1962-03-14'), toMs('2026-11-01'));
    expect(ticks.map((t) => t.label)).toEqual(['1970', '1980', '1990', '2000', '2010', '2020']);
  });

  it('switches to month ticks when zoomed into a short span', () => {
    // ~11.5 months: monthly would exceed 10 ticks, so quarterly
    expect(timeTicks(toMs('2024-01-15'), toMs('2024-12-31')).map((t) => t.label)).toEqual([
      'Apr 2024',
      'Jul 2024',
      'Oct 2024',
    ]);
    // ~4 months: monthly
    expect(timeTicks(toMs('2024-01-15'), toMs('2024-05-20'))).toHaveLength(4);
  });
});

describe('ageAt', () => {
  it('counts whole years, not calendar years', () => {
    expect(ageAt(toMs('1962-03-14'), toMs('2026-03-13'))).toBe(63);
    expect(ageAt(toMs('1962-03-14'), toMs('2026-03-14'))).toBe(64);
  });
});

describe('packSpans', () => {
  it('stacks overlapping spans and reuses rows once a span ends', () => {
    const rows = packSpans(
      [ev('2000-01-01', '2005-01-01'), ev('2002-01-01', '2003-01-01'), ev('2006-01-01', '2007-01-01')],
      toMs('2026-01-01'),
    );
    expect(rows).toHaveLength(2);
    expect(rows[0]!.map((i) => i.events[0]!.start)).toEqual(['2000-01-01', '2006-01-01']);
  });

  it('runs ongoing spans to the open end', () => {
    const rows = packSpans([ev('2010-01-01')], toMs('2026-01-01'));
    expect(rows[0]?.[0]?.end).toBe(toMs('2026-01-01'));
  });
});

describe('clusterByDay', () => {
  it('groups same-day events into one mark', () => {
    const items = clusterByDay([ev('2020-01-05'), ev('2020-01-05'), ev('2021-02-01')]);
    expect(items.map((i) => i.events.length)).toEqual([2, 1]);
  });
});

describe('hitTest', () => {
  const x = (ms: number) => (ms - toMs('2000-01-01')) / 86_400_000; // 1px per day
  const items = clusterByDay([ev('2000-01-11'), ev('2000-01-31')]);

  it('finds the nearest mark within the slop distance', () => {
    expect(hitTest(items, x, 13)?.start).toBe(toMs('2000-01-11'));
    expect(hitTest(items, x, 21)).toBeUndefined();
  });
});
