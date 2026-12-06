import { useState } from 'react';
import type { TimelineEvent } from '../../fhir/types.ts';
import { PriorAuthError, priorAuthApi } from '../../priorAuth/api.ts';
import { editedFromProposal, initialForm, issuesByItem, toAnswerSet } from '../../priorAuth/model.ts';
import type { Answer, Question, Run, ValidationIssue } from '../../priorAuth/types.ts';
import { Citation } from './Citation.tsx';
import { IssueList } from './IssueList.tsx';

interface Props {
  run: Run;
  index: Map<string, TimelineEvent>;
  onSubmitted: (run: Run) => void;
}

/**
 * HUMAN_REVIEW: the clinician sees each proposed answer with the records it
 * cites and any issues the gate raised, corrects what's wrong, and confirms.
 * Nothing is submitted until they do, and the service validates again.
 */
export function ReviewForm({ run, index, onSubmitted }: Props) {
  const proposed = run.prefill?.answers;
  const [form, setForm] = useState(() => initialForm(run.questions, proposed));
  const [issues, setIssues] = useState<ValidationIssue[]>(run.issues);
  const [inputErrors, setInputErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const grouped = issuesByItem(issues, run.questions);
  const proposals = new Map((proposed?.answers ?? []).map((a) => [a.linkId, a]));

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    const { answers, errors } = toAnswerSet(run.questions, form, proposed);
    setInputErrors(errors);
    if (Object.keys(errors).length) return;
    setSubmitting(true);
    setError(null);
    try {
      onSubmitted(await priorAuthApi.review(run.id, answers));
    } catch (e) {
      const failure = e as PriorAuthError;
      setError(failure.message);
      if (failure.issues?.length) setIssues(failure.issues);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <form className="pa-review" onSubmit={submit}>
      {grouped.get('') && <IssueList issues={grouped.get('')!} />}
      {run.questions.map((q) => (
        <fieldset key={q.linkId} className="pa-item">
          <legend>
            {q.text}
            {q.required ? <span className="required"> required</span> : <span className="muted"> optional</span>}
          </legend>
          <div className="pa-item-row">
            <ValueInput question={q} value={form[q.linkId] ?? ''} onChange={(v) => setForm({ ...form, [q.linkId]: v })} />
            {proposals.has(q.linkId) && editedFromProposal(q, form, proposed) && <span className="tag">edited</span>}
            {!proposals.has(q.linkId) && <span className="tag">not proposed</span>}
          </div>
          {inputErrors[q.linkId] && <p className="field-error">{inputErrors[q.linkId]}</p>}
          <Proposal answer={proposals.get(q.linkId)} index={index} />
          {grouped.get(q.linkId) && <IssueList issues={grouped.get(q.linkId)!} />}
        </fieldset>
      ))}
      {error && (
        <p className="field-error" role="alert">
          {error}
        </p>
      )}
      <button type="submit" className="primary" disabled={submitting}>
        {submitting ? 'Submitting…' : 'Confirm answers and submit to payer'}
      </button>
    </form>
  );
}

function ValueInput({ question, value, onChange }: { question: Question; value: string; onChange: (v: string) => void }) {
  const id = `pa-${question.linkId}`;
  switch (question.type) {
    case 'boolean':
      return (
        <select id={id} aria-label={question.text} value={value} onChange={(e) => onChange(e.target.value)}>
          <option value="">—</option>
          <option value="yes">Yes</option>
          <option value="no">No</option>
        </select>
      );
    case 'date':
      return <input id={id} aria-label={question.text} type="date" value={value} onChange={(e) => onChange(e.target.value)} />;
    default:
      return (
        <input
          id={id}
          aria-label={question.text}
          type="text"
          inputMode={question.type === 'decimal' ? 'decimal' : 'text'}
          value={value}
          onChange={(e) => onChange(e.target.value)}
        />
      );
  }
}

/** What the model proposed for an item and why. */
export function Proposal({ answer, index }: { answer: Answer | undefined; index: Map<string, TimelineEvent> }) {
  if (!answer) return null;
  return (
    <div className="pa-proposal">
      {answer.rationale && <p className="muted small">Model's rationale: {answer.rationale}</p>}
      {answer.evidence?.length ? (
        <ul className="citations">
          {answer.evidence.map((ref) => (
            <li key={ref}>
              <Citation reference={ref} index={index} />
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
