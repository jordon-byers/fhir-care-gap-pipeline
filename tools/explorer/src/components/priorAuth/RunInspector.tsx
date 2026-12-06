import type { TimelineEvent } from '../../fhir/types.ts';
import { jaegerRunSearchUrl, stateLabel } from '../../priorAuth/model.ts';
import type { Answer, Graph, Question, Run } from '../../priorAuth/types.ts';
import { IssueList } from './IssueList.tsx';
import { Proposal, ReviewForm } from './ReviewForm.tsx';
import { StateGraph } from './StateGraph.tsx';

interface Props {
  run: Run;
  graph: Graph;
  index: Map<string, TimelineEvent>;
  onChange: (run: Run) => void;
}

/** Where the service's traces are browsable; the service exports them with its jaeger profile. */
const JAEGER_URL: string = import.meta.env.VITE_JAEGER_URL ?? 'http://localhost:16686';

const time = (iso: string) =>
  new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit', second: '2-digit', fractionalSecondDigits: 3 });

/** Everything one run did, in the order it happened: graph, history, coverage, pre-fill, review, outcome. */
export function RunInspector({ run, graph, index, onChange }: Props) {
  const inReview = run.state === 'HUMAN_REVIEW';
  return (
    <div className="pa-run">
      <header className="pa-run-head">
        <h2>
          {run.service.display} <span className={`badge state-${run.stateKind.toLowerCase()}`}>{stateLabel(run.state)}</span>
        </h2>
        <p className="muted small">
          Run <code>{run.id.slice(0, 8)}</code> · started {new Date(run.createdAt).toLocaleString()} ·{' '}
          <a href={jaegerRunSearchUrl(JAEGER_URL, run.id)} target="_blank" rel="noreferrer" title="Needs prior-auth-service running with the jaeger profile">
            Traces in Jaeger ↗
          </a>
        </p>
      </header>

      <div className="pa-graph-scroll">
        <StateGraph graph={graph} history={run.history} current={run.state} />
      </div>

      <section>
        <h3>History</h3>
        <ol className="pa-history">
          {run.history.map((t, i) => (
            <li key={i}>
              <span className="muted nowrap">{time(t.at)}</span>
              <strong>{stateLabel(t.to)}</strong>
              <span>{t.note}</span>
            </li>
          ))}
        </ol>
      </section>

      {run.coverage && (
        <section>
          <h3>Coverage requirements (CRD)</h3>
          <p>
            <strong>{run.coverage.summary}</strong>
          </p>
          <p className="muted">{run.coverage.detail}</p>
        </section>
      )}

      {run.prefill && (
        <section>
          <h3>Pre-fill (DTR)</h3>
          <p>
            Pre-filled by <strong>{run.prefill.source}</strong>
            {run.prefill.error
              ? `; it failed: ${run.prefill.error}`
              : `; ${run.prefill.answers.answers.length} answer(s) got past the validation gate.`}
          </p>
          {run.prefill.rawOutput != null && (
            <details>
              <summary>Model output, exactly as returned</summary>
              <pre className="code">{run.prefill.rawOutput}</pre>
            </details>
          )}
        </section>
      )}

      {inReview ? (
        <section>
          <h3>Clinician review</h3>
          <ReviewForm key={run.id + run.updatedAt} run={run} index={index} onSubmitted={onChange} />
        </section>
      ) : run.submittedAnswers ? (
        <section>
          <h3>Confirmed answers</h3>
          <AnswersTable questions={run.questions} proposed={run.prefill?.answers.answers ?? []} confirmed={run.submittedAnswers.answers} index={index} />
        </section>
      ) : null}

      {!inReview && run.issues.length > 0 && <IssueList issues={run.issues} />}

      {(run.decision || run.failure) && (
        <section>
          <h3>Outcome (PAS)</h3>
          {run.decision && (
            <>
              <p>
                <span className={`badge state-terminal outcome-${run.decision.outcome.toLowerCase()}`}>{stateLabel(run.decision.outcome)}</span>
                {run.decision.authorizationNumber && (
                  <>
                    {' '}
                    authorization <code>{run.decision.authorizationNumber}</code>
                  </>
                )}
              </p>
              <ul>
                {run.decision.reasons.map((r, i) => (
                  <li key={i}>{r}</li>
                ))}
              </ul>
            </>
          )}
          {run.failure && <p className="field-error">{run.failure}</p>}
        </section>
      )}

      {run.submission && (
        <section>
          <h3>Payloads</h3>
          {run.submission.warnings.length > 0 && (
            <details>
              <summary>{run.submission.warnings.length} FHIR validation warning(s) on the PAS bundle</summary>
              <ul className="small">
                {run.submission.warnings.map((w, i) => (
                  <li key={i}>{w}</li>
                ))}
              </ul>
            </details>
          )}
          <details>
            <summary>PAS request bundle (Claim, use = preauthorization)</summary>
            <pre className="code">{pretty(run.submission.bundleJson)}</pre>
          </details>
          {run.decision && (
            <details>
              <summary>Payer ClaimResponse</summary>
              <pre className="code">{pretty(run.decision.claimResponseJson)}</pre>
            </details>
          )}
        </section>
      )}
    </div>
  );
}

function pretty(json: string): string {
  try {
    return JSON.stringify(JSON.parse(json), null, 2);
  } catch {
    return json;
  }
}

function display(answer: Answer | undefined): string {
  if (!answer) return '—';
  if (answer.valueBoolean != null) return answer.valueBoolean ? 'Yes' : 'No';
  return String(answer.valueDecimal ?? answer.valueDate ?? answer.valueString ?? '—');
}

function AnswersTable({ questions, proposed, confirmed, index }: { questions: Question[]; proposed: Answer[]; confirmed: Answer[]; index: Map<string, TimelineEvent> }) {
  const p = new Map(proposed.map((a) => [a.linkId, a]));
  const c = new Map(confirmed.map((a) => [a.linkId, a]));
  return (
    <table className="pa-answers">
      <thead>
        <tr>
          <th scope="col">Question</th>
          <th scope="col">Proposed</th>
          <th scope="col">Confirmed</th>
        </tr>
      </thead>
      <tbody>
        {questions.map((q) => {
          const changed = display(p.get(q.linkId)) !== display(c.get(q.linkId));
          return (
            <tr key={q.linkId}>
              <td>
                {q.text}
                <Proposal answer={c.get(q.linkId)} index={index} />
              </td>
              <td>{display(p.get(q.linkId))}</td>
              <td>
                {display(c.get(q.linkId))}
                {changed && p.has(q.linkId) && <span className="tag">changed</span>}
              </td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
