import { describe, expect, it } from 'vitest';
import type { TimelineEvent } from '../fhir/types.ts';
import {
  GRID,
  NODE,
  edgeKey,
  edgePath,
  editedFromProposal,
  graphSize,
  indexByRef,
  initialForm,
  issuesByItem,
  jaegerRunSearchUrl,
  nodeBox,
  resolveCitation,
  stateLabel,
  toAnswerSet,
  traversal,
} from './model.ts';
import type { AnswerSet, PaState, Question } from './types.ts';

const QUESTIONS: Question[] = [
  { linkId: 't2dm', text: 'T2DM?', type: 'boolean', required: true },
  { linkId: 'hba1c', text: 'HbA1c', type: 'decimal', required: true },
  { linkId: 'hba1c-date', text: 'When', type: 'date', required: true },
  { linkId: 'note', text: 'Note', type: 'string', required: false },
];

const PROPOSED: AnswerSet = {
  answers: [
    { linkId: 't2dm', valueBoolean: true, evidence: ['Condition/c1'], rationale: 'Problem list' },
    { linkId: 'hba1c', valueDecimal: 6.3, evidence: ['Observation/o1'] },
  ],
};

describe('graph layout', () => {
  it('gives every state its own cell inside the drawing', () => {
    const cells = Object.values(GRID).map((c) => `${c.col},${c.row}`);
    expect(new Set(cells).size).toBe(cells.length);
    const { width, height } = graphSize();
    for (const state of Object.keys(GRID) as PaState[]) {
      const box = nodeBox(state);
      expect(box.x + NODE.width).toBeLessThanOrEqual(width);
      expect(box.y + NODE.height).toBeLessThanOrEqual(height);
    }
  });

  it('routes adjacent edges straight and skipping edges over the top', () => {
    expect(edgePath('CREATED', 'COVERAGE_CHECK')).toMatch(/^M[\d.]+,[\d.]+ H[\d.]+$/);
    expect(edgePath('PREFILL', 'HUMAN_REVIEW')).toMatch(/^M.* C/);
    expect(edgePath('COVERAGE_CHECK', 'NO_PA_REQUIRED')).toMatch(/ V/);
    // The long failure exit drops from its source, then runs along an empty row.
    expect(edgePath('COVERAGE_CHECK', 'FAILED')).toBe(
      `M${nodeBox('COVERAGE_CHECK').x + NODE.width / 2},${nodeBox('COVERAGE_CHECK').y + NODE.height} ` +
        `V${nodeBox('FAILED').y + NODE.height / 2} H${nodeBox('FAILED').x}`,
    );
  });

  it('rejects states it has no cell for', () => {
    expect(() => nodeBox('NEW_STATE' as PaState)).toThrow(/update GRID/);
  });

  it('reads the path a run took from its history', () => {
    const { edges, states } = traversal([
      { from: null, to: 'CREATED', at: '', note: '' },
      { from: 'CREATED', to: 'COVERAGE_CHECK', at: '', note: '' },
      { from: 'COVERAGE_CHECK', to: 'NO_PA_REQUIRED', at: '', note: '' },
    ]);
    expect([...edges]).toEqual([edgeKey('CREATED', 'COVERAGE_CHECK'), edgeKey('COVERAGE_CHECK', 'NO_PA_REQUIRED')]);
    expect(states.has('PREFILL')).toBe(false);
  });

  it('labels states for people', () => {
    expect(stateLabel('COVERAGE_CHECK')).toBe('Coverage check');
    expect(stateLabel('HUMAN_REVIEW')).toBe('Clinician review');
    expect(stateLabel('APPROVED')).toBe('Approved');
  });
});

describe('review form', () => {
  it('starts from the proposals and leaves skipped items empty', () => {
    expect(initialForm(QUESTIONS, PROPOSED)).toEqual({ t2dm: 'yes', hba1c: '6.3', 'hba1c-date': '', note: '' });
    expect(initialForm(QUESTIONS, null)).toEqual({ t2dm: '', hba1c: '', 'hba1c-date': '', note: '' });
  });

  it('keeps citations on kept proposals and drops them on edited ones', () => {
    const form = { t2dm: 'yes', hba1c: '7.1', 'hba1c-date': '2026-10-22', note: '' };
    const { answers, errors } = toAnswerSet(QUESTIONS, form, PROPOSED);

    expect(errors).toEqual({});
    expect(answers.answers).toEqual([
      { linkId: 't2dm', valueBoolean: true, evidence: ['Condition/c1'], rationale: 'Problem list' },
      { linkId: 'hba1c', valueDecimal: 7.1 },
      { linkId: 'hba1c-date', valueDate: '2026-10-22' },
    ]);
    expect(editedFromProposal(QUESTIONS[1]!, form, PROPOSED)).toBe(true);
    expect(editedFromProposal(QUESTIONS[0]!, form, PROPOSED)).toBe(false);
  });

  it('catches values that cannot be sent as typed answers', () => {
    const { answers, errors } = toAnswerSet(QUESTIONS, { t2dm: 'no', hba1c: 'six', 'hba1c-date': '22/10/2026' }, null);
    expect(answers.answers).toEqual([{ linkId: 't2dm', valueBoolean: false }]);
    expect(Object.keys(errors)).toEqual(['hba1c', 'hba1c-date']);
  });

  it('groups issues by question; whole-output and unknown-item issues go under ""', () => {
    const grouped = issuesByItem([
      { linkId: null, code: 'malformed-output', message: '' },
      { linkId: 'favourite-colour', code: 'unknown-item', message: '' },
      { linkId: 't2dm', code: 'missing-required', message: '' },
      { linkId: 't2dm', code: 'no-evidence', message: '' },
    ], QUESTIONS);
    expect(grouped.get('')?.map((i) => i.code)).toEqual(['malformed-output', 'unknown-item']);
    expect(grouped.get('t2dm')).toHaveLength(2);
  });
});

describe('citations', () => {
  const events: TimelineEvent[] = [
    { kind: 'observation', start: '2026-10-22', display: 'Hemoglobin A1c', value: '6.3 %', ref: 'Observation/o1' },
    { kind: 'condition', start: '2015-08-02', display: 'Diabetes mellitus type 2', ref: 'Condition/c1' },
    { kind: 'encounter', start: '2020-01-05', display: 'Checkup' },
  ];
  const index = indexByRef(events);

  it('resolves references to the patient\'s records', () => {
    const result = resolveCitation('Observation/o1', index);
    expect(result.ok && result.event.display).toBe('Hemoglobin A1c');
  });

  it('says whether a miss is an invented record or one the explorer does not summarize', () => {
    expect(resolveCitation('Observation/stub-hba1c', index)).toEqual({ ok: false, reason: "Not in this patient's record" });
    expect(resolveCitation('DiagnosticReport/r1', index)).toEqual({
      ok: false,
      reason: "DiagnosticReport records aren't summarized by the explorer",
    });
  });
});

describe('traces', () => {
  it('searches Jaeger for every trace of a run by its run-id attribute', () => {
    const url = new URL(jaegerRunSearchUrl('http://localhost:16686/', 'run-1'));
    expect(url.origin + url.pathname).toBe('http://localhost:16686/search');
    expect(url.searchParams.get('service')).toBe('prior-auth-service');
    expect(JSON.parse(url.searchParams.get('tags')!)).toEqual({ 'pa.run.id': 'run-1' });
  });
});
