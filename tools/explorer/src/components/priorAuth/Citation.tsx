import type { TimelineEvent } from '../../fhir/types.ts';
import { resolveCitation } from '../../priorAuth/model.ts';

/** One cited FHIR reference, checked against the patient's records. */
export function Citation({ reference, index }: { reference: string; index: Map<string, TimelineEvent> }) {
  const result = resolveCitation(reference, index);
  if (result.ok) {
    const e = result.event;
    return (
      <span className="citation found" title={reference}>
        <span aria-hidden="true">✓</span> {e.display}
        {e.value ? ` ${e.value}` : ''} <span className="muted">· {e.start}</span>
      </span>
    );
  }
  return (
    <span className="citation missing" title={result.reason}>
      <span aria-hidden="true">✗</span> <code>{reference}</code> <span className="muted">· {result.reason}</span>
    </span>
  );
}
