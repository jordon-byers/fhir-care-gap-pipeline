/**
 * Compact, explorer-shaped view of one Synthea patient. A raw Synthea bundle
 * is megabytes of FHIR (claims, billing, provenance); the explorer only needs
 * dated clinical events, so the server summarizes each bundle once and the
 * browser never sees raw FHIR.
 */

export type EventKind =
  | 'encounter'
  | 'condition'
  | 'medication'
  | 'procedure'
  | 'immunization'
  | 'observation';

export interface TimelineEvent {
  kind: EventKind;
  /** ISO date (YYYY-MM-DD). */
  start: string;
  /** ISO date; spans only (encounters, conditions, procedures). Absent = point or ongoing. */
  end?: string;
  /** Human-readable name of the thing (condition, drug, test, visit type). */
  display: string;
  code?: string;
  /**
   * Conditions: SNOMED semantic tag from the display text, e.g. "disorder",
   * "finding", "situation". Synthea records social circumstances and care
   * situations as Conditions; the tag lets the UI separate them from diseases.
   * Observations: the FHIR category (laboratory, vital-signs, survey, ...).
   * Encounters: the encounter class (AMB, EMER, IMP, ...).
   */
  category?: string;
  /** Observations: rendered value with unit. */
  value?: string;
  /**
   * FHIR reference to the source record, e.g. "Observation/1c2d…". Synthea's
   * ids survive ingestion (bundle POSTs become PUTs with these ids), so the
   * same reference resolves in the FHIR store.
   */
  ref?: string;
}

export interface PatientHeader {
  id: string;
  name: string;
  gender: string;
  birthDate: string;
  deceasedDate?: string;
  city?: string;
  /** Distinct disorders ever recorded (semantic tag "disorder"). */
  disorders: string[];
  counts: Record<EventKind, number>;
  /** Last dated event in the record: Synthea's notion of "today" for this patient. */
  lastActivity: string;
}

export interface PatientSummary extends PatientHeader {
  events: TimelineEvent[];
  /** Every resource type in the bundle with its count, including the ones the timeline skips. */
  resourceCounts: Record<string, number>;
}
