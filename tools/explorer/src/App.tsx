import { useEffect, useMemo, useState } from 'react';
import { getJson } from './api.ts';
import { Overview } from './components/Overview.tsx';
import { PatientList } from './components/PatientList.tsx';
import { PatientView } from './components/PatientView.tsx';
import type { PatientHeader } from './fhir/types.ts';

/** `#/patient/<id>` selects a patient; anything else shows the population overview. */
function useHashRoute(): [string | null, (id: string | null) => void] {
  const read = () => {
    const match = /^#\/patient\/(.+)$/.exec(window.location.hash);
    return match ? decodeURIComponent(match[1]!) : null;
  };
  const [id, setId] = useState(read);
  useEffect(() => {
    const onChange = () => setId(read());
    window.addEventListener('hashchange', onChange);
    return () => window.removeEventListener('hashchange', onChange);
  }, []);
  const navigate = (next: string | null) => {
    window.location.hash = next ? `#/patient/${encodeURIComponent(next)}` : '#/';
  };
  return [id, navigate];
}

export default function App() {
  const [patients, setPatients] = useState<PatientHeader[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [selectedId, navigate] = useHashRoute();
  const [disorder, setDisorder] = useState<string | null>(null);

  useEffect(() => {
    getJson<PatientHeader[]>('/api/patients').then(setPatients, (e: Error) => setError(e.message));
  }, []);

  const listed = useMemo(
    () => (patients ?? []).filter((p) => !disorder || p.disorders.includes(disorder)),
    [patients, disorder],
  );
  const selected = patients?.find((p) => p.id === selectedId) ?? null;

  return (
    <div className="app">
      <header className="topbar">
        <button className="brand" onClick={() => navigate(null)}>
          Synthea Explorer
        </button>
        <span className="muted">
          {patients ? `${patients.length} synthetic patients · tools/synthea/output` : ''}
        </span>
      </header>

      <aside className="sidebar">
        {patients && (
          <PatientList
            patients={listed}
            selectedId={selectedId}
            onSelect={navigate}
            disorder={disorder}
            onClearDisorder={() => setDisorder(null)}
          />
        )}
      </aside>

      <main className="content">
        {error ? (
          <div className="notice" role="alert">
            <strong>Couldn't load Synthea data.</strong>
            <p>{error}</p>
          </div>
        ) : !patients ? (
          <p className="muted">Reading Synthea output…</p>
        ) : selected ? (
          <PatientView key={selected.id} header={selected} />
        ) : (
          <Overview patients={patients} activeDisorder={disorder} onPickDisorder={setDisorder} />
        )}
      </main>
    </div>
  );
}
