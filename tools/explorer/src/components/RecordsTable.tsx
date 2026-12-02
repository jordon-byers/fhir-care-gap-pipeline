import { useMemo, useState } from 'react';
import type { TimelineEvent } from '../fhir/types.ts';
import { ageAt, fmtDay, toMs } from '../timeline/layout.ts';

interface Props {
  title: string;
  events: TimelineEvent[];
  birthMs: number;
  isSpan: boolean;
}

const PAGE = 100;

/** The table view of one lane: every record, newest first, filterable. */
export function RecordsTable({ title, events, birthMs, isSpan }: Props) {
  const [query, setQuery] = useState('');
  const [limit, setLimit] = useState(PAGE);

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase();
    return [...events]
      .reverse()
      .filter((e) => !q || e.display.toLowerCase().includes(q) || (e.value ?? '').toLowerCase().includes(q));
  }, [events, query]);

  return (
    <section className="records">
      <div className="records-head">
        <h2>
          {title} <span className="muted">{rows.length.toLocaleString()}</span>
        </h2>
        <input
          type="search"
          placeholder={`Filter ${title.toLowerCase()}…`}
          value={query}
          onChange={(e) => {
            setQuery(e.target.value);
            setLimit(PAGE);
          }}
        />
      </div>
      <table>
        <thead>
          <tr>
            <th scope="col">{isSpan ? 'Onset' : 'Date'}</th>
            {isSpan && <th scope="col">Resolved</th>}
            <th scope="col">Name</th>
            <th scope="col">Detail</th>
            <th scope="col" className="num">
              Age
            </th>
          </tr>
        </thead>
        <tbody>
          {rows.slice(0, limit).map((e, i) => (
            <tr key={i}>
              <td className="nowrap">{fmtDay(toMs(e.start))}</td>
              {isSpan && <td className="nowrap">{e.end ? fmtDay(toMs(e.end)) : <span className="muted">ongoing</span>}</td>}
              <td>{e.display}</td>
              <td className="muted">{e.value ?? e.category ?? ''}</td>
              <td className="num">{ageAt(birthMs, toMs(e.start))}</td>
            </tr>
          ))}
          {rows.length === 0 && (
            <tr>
              <td colSpan={isSpan ? 5 : 4} className="muted">
                No records match.
              </td>
            </tr>
          )}
        </tbody>
      </table>
      {rows.length > limit && (
        <button className="show-more" onClick={() => setLimit(rows.length)}>
          Show all {rows.length.toLocaleString()}
        </button>
      )}
    </section>
  );
}
