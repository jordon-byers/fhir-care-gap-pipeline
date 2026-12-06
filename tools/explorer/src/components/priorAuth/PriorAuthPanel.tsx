import { useCallback, useEffect, useState } from 'react';
import type { TimelineEvent } from '../../fhir/types.ts';
import { priorAuthApi } from '../../priorAuth/api.ts';
import { stateLabel } from '../../priorAuth/model.ts';
import type { Graph, Prefiller, Run, RunSummary, Service } from '../../priorAuth/types.ts';
import { RunInspector } from './RunInspector.tsx';

interface Props {
  patientId: string;
  index: Map<string, TimelineEvent>;
}

interface Static {
  services: Service[];
  graph: Graph;
  prefiller: Prefiller;
}

/** Order a prior auth for this patient and inspect its runs. Talks to prior-auth-service via the dev proxy. */
export function PriorAuthPanel({ patientId, index }: Props) {
  const [setup, setSetup] = useState<Static | null>(null);
  const [runs, setRuns] = useState<RunSummary[]>([]);
  const [run, setRun] = useState<Run | null>(null);
  const [service, setService] = useState('');
  const [scenario, setScenario] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const refreshRuns = useCallback(
    () => priorAuthApi.runs(patientId).then(setRuns, (e: Error) => setError(e.message)),
    [patientId],
  );

  useEffect(() => {
    Promise.all([priorAuthApi.services(), priorAuthApi.graph(), priorAuthApi.prefiller()]).then(
      ([services, graph, prefiller]) => {
        setSetup({ services, graph, prefiller });
        setService(services.find((s) => s.priorAuthRequired)?.code ?? services[0]?.code ?? '');
      },
      (e: Error) => setError(e.message),
    );
    void refreshRuns();
  }, [refreshRuns]);

  const show = (next: Run) => {
    setRun(next);
    void refreshRuns();
  };

  const order = async (event: React.FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      show(await priorAuthApi.start(patientId, service, scenario));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const open = (id: string) => priorAuthApi.run(id).then(setRun, (e: Error) => setError(e.message));

  if (!setup) {
    return error ? (
      <div className="notice" role="alert">
        <strong>Prior-auth workbench unavailable.</strong>
        <p>{error}</p>
      </div>
    ) : (
      <p className="muted">Connecting to prior-auth-service…</p>
    );
  }

  const chosen = setup.services.find((s) => s.code === service);
  return (
    <div className="pa-layout">
      <aside className="pa-side">
        <form className="panel pa-order" onSubmit={order}>
          <h2>Order</h2>
          <label>
            Service
            <select value={service} onChange={(e) => setService(e.target.value)}>
              {setup.services.map((s) => (
                <option key={s.code} value={s.code}>
                  {s.display}
                </option>
              ))}
            </select>
          </label>
          {chosen && <p className="muted small">{chosen.priorAuthRequired ? `Payer questionnaire: ${chosen.questions.length} questions` : 'No prior auth on file for this service'}</p>}
          {setup.prefiller.stubScenarios.length > 0 && (
            <label>
              Stub model behaviour
              <select value={scenario} onChange={(e) => setScenario(e.target.value)}>
                {setup.prefiller.stubScenarios.map((s) => (
                  <option key={s} value={s === 'complete' ? '' : s}>
                    {s}
                  </option>
                ))}
              </select>
            </label>
          )}
          <p className="muted small">
            Pre-fill step: <strong>{setup.prefiller.name}</strong>
          </p>
          <button type="submit" className="primary" disabled={busy || !service}>
            {busy ? 'Running…' : 'Order and run'}
          </button>
          {error && (
            <p className="field-error" role="alert">
              {error}
            </p>
          )}
        </form>

        <section className="panel">
          <h2>
            Runs <span className="muted">{runs.length}</span>
          </h2>
          {runs.length === 0 ? (
            <p className="muted small">No prior-auth runs for this patient yet. Runs live in the service's memory until it restarts.</p>
          ) : (
            <ul className="pa-runs">
              {runs.map((r) => (
                <li key={r.id}>
                  <button className={run?.id === r.id ? 'selected' : ''} onClick={() => void open(r.id)}>
                    <span className="pl-name">{r.serviceDisplay}</span>
                    <span className="pl-meta">
                      {stateLabel(r.state)} · {new Date(r.updatedAt).toLocaleTimeString()}
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </section>
      </aside>

      <div className="pa-main">
        {run ? (
          <RunInspector run={run} graph={setup.graph} index={index} onChange={show} />
        ) : (
          <p className="muted">Order a service, or pick a run, to inspect it.</p>
        )}
      </div>
    </div>
  );
}
