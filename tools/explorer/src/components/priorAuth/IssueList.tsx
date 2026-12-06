import type { ValidationIssue } from '../../priorAuth/types.ts';

/**
 * Reviewer checks, which don't block submission: citation problems, and
 * answers to questions the questionnaire doesn't ask (the form has no field
 * for them, so they are never submitted). Everything else is a problem: with
 * the model output as a whole (malformed-output), or with an answer, which the
 * service won't accept until it's fixed.
 */
const WARNINGS = new Set(['no-evidence', 'bad-evidence', 'unknown-item']);

export function IssueList({ issues }: { issues: ValidationIssue[] }) {
  return (
    <ul className="issues">
      {issues.map((issue, i) => {
        const warning = WARNINGS.has(issue.code);
        return (
          <li key={i} className={warning ? 'warning' : 'error'}>
            <strong>{warning ? 'Check' : 'Problem'}</strong> <code>{issue.code}</code> {issue.message}
          </li>
        );
      })}
    </ul>
  );
}
