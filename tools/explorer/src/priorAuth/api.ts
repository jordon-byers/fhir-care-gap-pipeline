import type { AnswerSet, Graph, Prefiller, Run, RunSummary, Service, ValidationIssue } from './types.ts';

const BASE = '/api/prior-auth';

/** A failed call, with the service's per-item issues when it rejected answers (422). */
export class PriorAuthError extends Error {
  readonly status: number;
  readonly issues: ValidationIssue[];

  constructor(message: string, status: number, issues: ValidationIssue[] = []) {
    super(message);
    this.status = status;
    this.issues = issues;
  }
}

export const UNREACHABLE =
  'prior-auth-service is not reachable. Start it with `mvn -B -pl services/prior-auth-service spring-boot:run` ' +
  '(add -Dspring-boot.run.profiles=stub-prefill for the fixture model stub), or set PRIOR_AUTH_URL for the dev server.';

async function call<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response;
  try {
    res = await fetch(BASE + path, init);
  } catch {
    throw new PriorAuthError(UNREACHABLE, 0);
  }
  const text = await res.text();
  let body: unknown;
  try {
    body = text ? JSON.parse(text) : undefined;
  } catch {
    body = undefined;
  }
  if (!res.ok) {
    // The dev proxy answers 5xx with no JSON body when nothing listens on the target.
    if (res.status >= 500 && body === undefined) throw new PriorAuthError(UNREACHABLE, res.status);
    const problem = (body ?? {}) as { detail?: string; title?: string; issues?: ValidationIssue[] };
    throw new PriorAuthError(problem.detail ?? problem.title ?? `${res.status} ${res.statusText}`, res.status,
      problem.issues ?? []);
  }
  return body as T;
}

const post = <T>(path: string, body: unknown) =>
  call<T>(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

export const priorAuthApi = {
  services: () => call<Service[]>('/services'),
  graph: () => call<Graph>('/graph'),
  prefiller: () => call<Prefiller>('/prefiller'),
  runs: (patientId: string) => call<RunSummary[]>(`/runs?patientId=${encodeURIComponent(patientId)}`),
  run: (id: string) => call<Run>(`/runs/${encodeURIComponent(id)}`),
  start: (patientId: string, serviceCode: string, stubScenario?: string) =>
    post<Run>('/runs', { patientId, serviceCode, stubScenario: stubScenario || undefined }),
  review: (id: string, answers: AnswerSet) => post<Run>(`/runs/${encodeURIComponent(id)}/review`, answers),
};
