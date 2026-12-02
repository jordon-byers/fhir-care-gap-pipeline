import type { EventKind } from './fhir/types.ts';

export interface LaneDef {
  kind: EventKind;
  label: string;
  /** Categorical palette slot, assigned in fixed order (see index.css). */
  color: string;
  /** Spans have duration (conditions); points are dated marks clustered by day. */
  shape: 'span' | 'point';
}

export const LANES: LaneDef[] = [
  { kind: 'encounter', label: 'Encounters', color: 'var(--series-1)', shape: 'point' },
  { kind: 'condition', label: 'Conditions', color: 'var(--series-2)', shape: 'span' },
  { kind: 'medication', label: 'Medications', color: 'var(--series-3)', shape: 'point' },
  { kind: 'procedure', label: 'Procedures', color: 'var(--series-4)', shape: 'point' },
  { kind: 'immunization', label: 'Immunizations', color: 'var(--series-5)', shape: 'point' },
  { kind: 'observation', label: 'Labs & vitals', color: 'var(--series-6)', shape: 'point' },
];

/** The Conditions lane shows disorders by default; social findings are opt-in. */
export const showOnLane = (kind: EventKind, category: string | undefined, showFindings: boolean): boolean =>
  kind !== 'condition' || showFindings || category === 'disorder';
