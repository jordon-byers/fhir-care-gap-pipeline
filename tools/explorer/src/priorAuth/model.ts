import type { TimelineEvent } from '../fhir/types.ts';
import type { Answer, AnswerSet, PaState, Question, StateKind, Transition, ValidationIssue } from './types.ts';

/*
 * Pure logic behind the run inspector: no React, no fetch, unit-tested.
 */

// ---- state graph -----------------------------------------------------------

/**
 * Hand-placed grid cells: the happy path runs along row 1, outcomes stack in
 * the last column, and the two exits (no prior auth, failure) sit off the
 * main row so no edge crosses a node. The service owns the graph's edges; a
 * state missing here is a contract change the inspector should fail loudly on.
 */
export const GRID: Record<PaState, { col: number; row: number }> = {
  NO_PA_REQUIRED: { col: 1, row: 0 },
  CREATED: { col: 0, row: 1 },
  COVERAGE_CHECK: { col: 1, row: 1 },
  PREFILL: { col: 2, row: 1 },
  VALIDATION: { col: 3, row: 1 },
  HUMAN_REVIEW: { col: 4, row: 1 },
  SUBMITTED: { col: 5, row: 1 },
  APPROVED: { col: 6, row: 1 },
  DENIED: { col: 6, row: 2 },
  PENDED: { col: 6, row: 3 },
  FAILED: { col: 6, row: 4 },
};

export const NODE = { width: 112, height: 34, colGap: 136, rowGap: 52, pad: 12 } as const;

export const graphSize = () => ({
  width: NODE.pad * 2 + 6 * NODE.colGap + NODE.width,
  height: NODE.pad * 2 + 4 * NODE.rowGap + NODE.height,
});

/** Top-left corner of a state's box. */
export function nodeBox(state: PaState): { x: number; y: number } {
  const cell = GRID[state];
  if (!cell) throw new Error(`No layout for state ${state}; update GRID in priorAuth/model.ts`);
  return { x: NODE.pad + cell.col * NODE.colGap, y: NODE.pad + cell.row * NODE.rowGap };
}

/**
 * SVG path for an edge. Same row and adjacent: a straight line. Same row,
 * skipping columns (pre-fill failed → review): an arc over the nodes it
 * skips. Same column: vertical. Otherwise an elbow, turning between the two
 * columns when they're adjacent and straight down from the source when not.
 */
export function edgePath(from: PaState, to: PaState): string {
  const a = nodeBox(from);
  const b = nodeBox(to);
  const midY = (box: { y: number }) => box.y + NODE.height / 2;
  const left = (box: { x: number }) => box.x;
  const right = (box: { x: number }) => box.x + NODE.width;
  const centerX = (box: { x: number }) => box.x + NODE.width / 2;

  if (a.y === b.y) {
    if (b.x - a.x === NODE.colGap) return `M${right(a)},${midY(a)} H${left(b)}`;
    const lift = NODE.rowGap * 0.7;
    return `M${centerX(a)},${a.y} C${centerX(a)},${a.y - lift} ${centerX(b)},${b.y - lift} ${centerX(b)},${b.y}`;
  }
  if (a.x === b.x) {
    return b.y < a.y ? `M${centerX(a)},${a.y} V${b.y + NODE.height}` : `M${centerX(a)},${a.y + NODE.height} V${b.y}`;
  }
  if (b.x - a.x === NODE.colGap) {
    const turnX = (right(a) + left(b)) / 2;
    return `M${right(a)},${midY(a)} H${turnX} V${midY(b)} H${left(b)}`;
  }
  return `M${centerX(a)},${a.y + NODE.height} V${midY(b)} H${left(b)}`;
}

export const edgeKey = (from: PaState | null, to: PaState) => `${from ?? ''}>${to}`;

/** What a run's history covered: the edges it took and the states it passed through. */
export function traversal(history: Transition[]): { edges: Set<string>; states: Set<PaState> } {
  return {
    edges: new Set(history.filter((t) => t.from).map((t) => edgeKey(t.from, t.to))),
    states: new Set(history.map((t) => t.to)),
  };
}

const LABELS: Partial<Record<PaState, string>> = {
  NO_PA_REQUIRED: 'No PA needed',
  HUMAN_REVIEW: 'Clinician review',
  COVERAGE_CHECK: 'Coverage check',
};

/** "COVERAGE_CHECK" → "Coverage check". */
export const stateLabel = (state: PaState): string =>
  LABELS[state] ?? state.charAt(0) + state.slice(1).toLowerCase().replaceAll('_', ' ');

/** Who acts, in words: shown on every node so the kind never rests on styling alone. */
export const KIND_LABEL: Record<StateKind, string> = {
  DETERMINISTIC: 'rules',
  MODEL: 'model',
  HUMAN: 'clinician',
  TERMINAL: 'outcome',
};

// ---- review form -----------------------------------------------------------

/** One text value per question, as form inputs hold them ("" = unanswered). */
export type FormValues = Record<string, string>;

function valueText(question: Question, answer: Answer | undefined): string {
  if (!answer) return '';
  switch (question.type) {
    case 'boolean':
      return answer.valueBoolean == null ? '' : answer.valueBoolean ? 'yes' : 'no';
    case 'decimal':
      return answer.valueDecimal == null ? '' : String(answer.valueDecimal);
    case 'date':
      return answer.valueDate ?? '';
    case 'string':
      return answer.valueString ?? '';
  }
}

const byLinkId = (answers: AnswerSet | null | undefined) =>
  new Map((answers?.answers ?? []).map((a) => [a.linkId, a]));

/** Starts the form from the model's proposals; questions it skipped start empty. */
export function initialForm(questions: Question[], proposed: AnswerSet | null | undefined): FormValues {
  const answers = byLinkId(proposed);
  return Object.fromEntries(questions.map((q) => [q.linkId, valueText(q, answers.get(q.linkId))]));
}

/**
 * The clinician's confirmed answers. Unanswered items are left out so the
 * service reports them. A kept proposal keeps its citations and rationale; a
 * changed one drops them, because they argued for a different value.
 */
export function toAnswerSet(
  questions: Question[],
  form: FormValues,
  proposed: AnswerSet | null | undefined,
): { answers: AnswerSet; errors: Record<string, string> } {
  const proposals = byLinkId(proposed);
  const answers: Answer[] = [];
  const errors: Record<string, string> = {};
  for (const q of questions) {
    const text = (form[q.linkId] ?? '').trim();
    if (!text) continue;
    let answer: Answer;
    switch (q.type) {
      case 'boolean':
        answer = { linkId: q.linkId, valueBoolean: text === 'yes' };
        break;
      case 'decimal': {
        const value = Number(text);
        if (!Number.isFinite(value)) {
          errors[q.linkId] = `"${text}" is not a number`;
          continue;
        }
        answer = { linkId: q.linkId, valueDecimal: value };
        break;
      }
      case 'date':
        if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) {
          errors[q.linkId] = 'Use YYYY-MM-DD';
          continue;
        }
        answer = { linkId: q.linkId, valueDate: text };
        break;
      case 'string':
        answer = { linkId: q.linkId, valueString: text };
        break;
    }
    const proposal = proposals.get(q.linkId);
    if (proposal && valueText(q, proposal) === text) {
      if (proposal.evidence?.length) answer.evidence = proposal.evidence;
      if (proposal.rationale) answer.rationale = proposal.rationale;
    }
    answers.push(answer);
  }
  return { answers: { answers }, errors };
}

/** Whether the clinician's value differs from what the model proposed for an item. */
export function editedFromProposal(question: Question, form: FormValues, proposed: AnswerSet | null | undefined) {
  const proposal = byLinkId(proposed).get(question.linkId);
  return (form[question.linkId] ?? '').trim() !== valueText(question, proposal);
}

/**
 * Issues keyed by question. Issues about the output as a whole, and about
 * items the questionnaire doesn't have (a hallucinated question has no form
 * field to sit under), go under "".
 */
export function issuesByItem(issues: ValidationIssue[], questions: Question[]): Map<string, ValidationIssue[]> {
  const known = new Set(questions.map((q) => q.linkId));
  const grouped = new Map<string, ValidationIssue[]>();
  for (const issue of issues) {
    const key = issue.linkId && known.has(issue.linkId) ? issue.linkId : '';
    grouped.set(key, [...(grouped.get(key) ?? []), issue]);
  }
  return grouped;
}

// ---- citations -------------------------------------------------------------

/** The patient's records by FHIR reference, for checking what a citation points at. */
export function indexByRef(events: TimelineEvent[]): Map<string, TimelineEvent> {
  return new Map(events.filter((e) => e.ref).map((e) => [e.ref!, e]));
}

/**
 * Resolved, or why not: a citation to a record this patient doesn't have is
 * either invented or about someone else, and a reviewer should know which
 * answers lean on one.
 */
export function resolveCitation(
  ref: string,
  index: Map<string, TimelineEvent>,
): { ok: true; event: TimelineEvent } | { ok: false; reason: string } {
  const event = index.get(ref);
  if (event) return { ok: true, event };
  const type = ref.split('/')[0] ?? '';
  const timelineTypes = new Set([...index.keys()].map((k) => k.split('/')[0]));
  return {
    ok: false,
    reason: timelineTypes.has(type) || index.size === 0
      ? 'Not in this patient\'s record'
      : `${type} records aren't summarized by the explorer`,
  };
}

// ---- traces ----------------------------------------------------------------

/**
 * Jaeger search for every trace of one run. A run spans two requests (start,
 * then review), so two traces; their workflow spans share the pa.run.id
 * attribute, which Jaeger's tag search matches.
 */
export function jaegerRunSearchUrl(base: string, runId: string): string {
  const params = new URLSearchParams({
    service: 'prior-auth-service',
    tags: JSON.stringify({ 'pa.run.id': runId }),
    lookback: '2d',
    limit: '20',
  });
  return `${base.replace(/\/+$/, '')}/search?${params}`;
}
