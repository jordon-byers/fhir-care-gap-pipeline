/**
 * The prior-auth-service HTTP contract, mirrored from its Java records
 * (api/RunView, api/PriorAuthController). Instants and dates arrive as ISO
 * strings.
 */

export type PaState =
  | 'CREATED'
  | 'COVERAGE_CHECK'
  | 'NO_PA_REQUIRED'
  | 'PREFILL'
  | 'VALIDATION'
  | 'HUMAN_REVIEW'
  | 'SUBMITTED'
  | 'APPROVED'
  | 'DENIED'
  | 'PENDED'
  | 'FAILED';

/** Who acts in a state: rules, the model, a person, or nobody (the run is over). */
export type StateKind = 'DETERMINISTIC' | 'MODEL' | 'HUMAN' | 'TERMINAL';

export interface Graph {
  nodes: { state: PaState; kind: StateKind }[];
  edges: { from: PaState; to: PaState }[];
}

export type QuestionType = 'boolean' | 'decimal' | 'date' | 'string';

export interface Question {
  linkId: string;
  text: string;
  type: QuestionType;
  required: boolean;
}

export interface Service {
  code: string;
  display: string;
  priorAuthRequired: boolean;
  summary: string;
  detail: string;
  questions: Question[];
}

export interface Prefiller {
  name: string;
  /** Empty unless the service runs with the stub-prefill profile. */
  stubScenarios: string[];
}

export interface Answer {
  linkId: string;
  valueBoolean?: boolean | null;
  valueDecimal?: number | null;
  valueDate?: string | null;
  valueString?: string | null;
  evidence?: string[] | null;
  rationale?: string | null;
}

export interface AnswerSet {
  answers: Answer[];
}

export interface ValidationIssue {
  /** Null for problems with the output as a whole (e.g. malformed-output). */
  linkId: string | null;
  code: string;
  message: string;
}

export interface Transition {
  from: PaState | null;
  to: PaState;
  at: string;
  note: string;
}

export interface Run {
  id: string;
  patientId: string;
  service: { code: string; display: string; claimType: string };
  state: PaState;
  stateKind: StateKind;
  createdAt: string;
  updatedAt: string;
  coverage: { priorAuthRequired: boolean; summary: string; detail: string; questionnaireUrl: string | null } | null;
  questions: Question[];
  prefill: { source: string; answers: AnswerSet; error: string | null; rawOutput: string | null } | null;
  issues: ValidationIssue[];
  submittedAnswers: AnswerSet | null;
  submission: { bundleJson: string; warnings: string[] } | null;
  decision: {
    outcome: 'APPROVED' | 'DENIED' | 'PENDED';
    reasons: string[];
    authorizationNumber: string | null;
    claimResponseJson: string;
  } | null;
  failure: string | null;
  history: Transition[];
}

export interface RunSummary {
  id: string;
  patientId: string;
  serviceDisplay: string;
  state: PaState;
  updatedAt: string;
}
