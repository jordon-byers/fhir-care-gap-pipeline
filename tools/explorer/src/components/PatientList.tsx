import { useMemo, useState } from 'react';
import type { PatientHeader } from '../fhir/types.ts';
import { describeAge } from '../format.ts';

interface Props {
  patients: PatientHeader[];
  selectedId: string | null;
  onSelect: (id: string) => void;
  disorder: string | null;
  onClearDisorder: () => void;
}

export function PatientList({ patients, selectedId, onSelect, disorder, onClearDisorder }: Props) {
  const [query, setQuery] = useState('');
  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? patients.filter((p) => `${p.name} ${p.city ?? ''}`.toLowerCase().includes(q)) : patients;
  }, [patients, query]);

  return (
    <nav aria-label="Patients">
      <input
        className="search"
        type="search"
        placeholder="Search name or city…"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
      />
      {disorder && (
        <div className="chip">
          <span>Has: {disorder}</span>
          <button aria-label={`Clear filter ${disorder}`} onClick={onClearDisorder}>
            ×
          </button>
        </div>
      )}
      <p className="muted small list-count">
        {shown.length} patient{shown.length === 1 ? '' : 's'}
      </p>
      <ul className="patient-list">
        {shown.map((p) => (
          <li key={p.id}>
            <button className={p.id === selectedId ? 'selected' : ''} onClick={() => onSelect(p.id)}>
              <span className="pl-name">{p.name}</span>
              <span className="pl-meta">
                {p.gender === 'female' ? 'F' : p.gender === 'male' ? 'M' : '?'} · {describeAge(p)}
                {p.city ? ` · ${p.city}` : ''}
              </span>
            </button>
          </li>
        ))}
      </ul>
    </nav>
  );
}
