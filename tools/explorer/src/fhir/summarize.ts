import type { EventKind, PatientSummary, TimelineEvent } from './types.ts';

/*
 * Pure summarizer: Synthea FHIR R4 bundle JSON -> PatientSummary.
 * No DOM or Node APIs, so the dev server and the unit tests share it.
 *
 * Field choices follow what Synthea actually emits (checked against real
 * output): Procedure uses performedPeriod (never performedDateTime),
 * Condition uses onsetDateTime/abatementDateTime, Observation uses
 * effectiveDateTime, MedicationRequest uses authoredOn.
 */

// Minimal structural typing of the FHIR we read; everything else is ignored.
interface Coding { system?: string; code?: string; display?: string }
interface CodeableConcept { text?: string; coding?: Coding[] }
interface Period { start?: string; end?: string }
interface Resource { resourceType: string; id?: string; [key: string]: unknown }
interface Bundle { resourceType: string; entry?: { fullUrl?: string; resource?: Resource }[] }

const day = (value: unknown): string | undefined =>
  typeof value === 'string' && value.length >= 10 ? value.slice(0, 10) : undefined;

const conceptText = (cc: unknown): string => {
  const c = cc as CodeableConcept | undefined;
  return c?.text ?? c?.coding?.find((x) => x.display)?.display ?? 'Unknown';
};

const conceptCode = (cc: unknown): string | undefined =>
  (cc as CodeableConcept | undefined)?.coding?.[0]?.code;

/** "Prediabetes (finding)" -> "finding"; untagged text -> undefined. */
export const semanticTag = (display: string): string | undefined =>
  /\(([a-z ]+)\)\s*$/.exec(display)?.[1];

/** Strips the SNOMED semantic tag for display: "Prediabetes (finding)" -> "Prediabetes". */
export const withoutTag = (display: string): string =>
  display.replace(/\s*\([a-z ]+\)\s*$/, '');

/** Synthea appends digits to names to keep them unique: "Anibal829" -> "Anibal". */
export const humanName = (raw: string): string => raw.replace(/\d+/g, '').trim();

function observationValue(r: Resource): string | undefined {
  const q = r.valueQuantity as { value?: number; unit?: string } | undefined;
  if (q?.value !== undefined) {
    const rounded = Math.round(q.value * 100) / 100;
    return q.unit ? `${rounded} ${q.unit}` : String(rounded);
  }
  if (r.valueCodeableConcept) return conceptText(r.valueCodeableConcept);
  if (typeof r.valueString === 'string') return r.valueString;
  const components = r.component as { code?: CodeableConcept; valueQuantity?: { value?: number; unit?: string } }[] | undefined;
  if (components?.length) {
    // Blood pressure and similar panels: "120/80 mm[Hg]"
    const values = components
      .map((c) => c.valueQuantity?.value)
      .filter((v): v is number => v !== undefined)
      .map((v) => Math.round(v));
    const unit = components[0]?.valueQuantity?.unit;
    if (values.length) return `${values.join('/')}${unit ? ` ${unit}` : ''}`;
  }
  return undefined;
}

export function summarizeBundle(bundle: Bundle): PatientSummary | null {
  const resources = (bundle.entry ?? [])
    .map((e) => ({ fullUrl: e.fullUrl, resource: e.resource }))
    .filter((e): e is { fullUrl: string | undefined; resource: Resource } => !!e.resource);

  const patient = resources.find((e) => e.resource.resourceType === 'Patient')?.resource;
  if (!patient) return null; // hospital / practitioner directory bundles

  // medicationReference points at a Medication entry in the same bundle.
  const medicationsByRef = new Map<string, Resource>();
  for (const { fullUrl, resource } of resources) {
    if (resource.resourceType === 'Medication') {
      if (fullUrl) medicationsByRef.set(fullUrl, resource);
      if (resource.id) medicationsByRef.set(`Medication/${resource.id}`, resource);
    }
  }

  const resourceCounts: Record<string, number> = {};
  const events: TimelineEvent[] = [];
  let current: Resource | undefined;
  const push = (kind: EventKind, start: string | undefined, rest: Omit<TimelineEvent, 'kind' | 'start'>) => {
    const ref = current?.id ? `${current.resourceType}/${current.id}` : undefined;
    if (start) events.push({ kind, start, ...rest, ...(ref ? { ref } : {}) });
  };

  for (const { resource: r } of resources) {
    current = r;
    resourceCounts[r.resourceType] = (resourceCounts[r.resourceType] ?? 0) + 1;
    switch (r.resourceType) {
      case 'Encounter': {
        const period = r.period as Period | undefined;
        const types = r.type as CodeableConcept[] | undefined;
        push('encounter', day(period?.start), {
          end: day(period?.end),
          display: conceptText(types?.[0]),
          code: conceptCode(types?.[0]),
          category: (r.class as Coding | undefined)?.code,
        });
        break;
      }
      case 'Condition': {
        const display = conceptText(r.code);
        push('condition', day(r.onsetDateTime), {
          end: day(r.abatementDateTime),
          display: withoutTag(display),
          code: conceptCode(r.code),
          category: semanticTag(display),
        });
        break;
      }
      case 'MedicationRequest': {
        let concept: unknown = r.medicationCodeableConcept;
        const ref = (r.medicationReference as { reference?: string } | undefined)?.reference;
        if (!concept && ref) concept = medicationsByRef.get(ref)?.code;
        push('medication', day(r.authoredOn), {
          display: conceptText(concept),
          code: conceptCode(concept),
        });
        break;
      }
      case 'Procedure': {
        const period = r.performedPeriod as Period | undefined;
        const display = conceptText(r.code);
        push('procedure', day(period?.start ?? r.performedDateTime), {
          end: day(period?.end),
          display: withoutTag(display),
          code: conceptCode(r.code),
        });
        break;
      }
      case 'Immunization':
        push('immunization', day(r.occurrenceDateTime), {
          display: conceptText(r.vaccineCode),
          code: conceptCode(r.vaccineCode),
        });
        break;
      case 'Observation': {
        const categories = r.category as CodeableConcept[] | undefined;
        push('observation', day(r.effectiveDateTime), {
          display: conceptText(r.code),
          code: conceptCode(r.code),
          category: categories?.[0]?.coding?.[0]?.code,
          value: observationValue(r),
        });
        break;
      }
    }
  }

  events.sort((a, b) => a.start.localeCompare(b.start));

  const counts: Record<EventKind, number> = {
    encounter: 0, condition: 0, medication: 0, procedure: 0, immunization: 0, observation: 0,
  };
  for (const e of events) counts[e.kind]++;

  const name = (patient.name as { given?: string[]; family?: string }[] | undefined)?.[0];
  const address = (patient.address as { city?: string }[] | undefined)?.[0];
  const disorders = [
    ...new Set(events.filter((e) => e.kind === 'condition' && e.category === 'disorder').map((e) => e.display)),
  ].sort();
  const deceasedDate = day(patient.deceasedDateTime);
  const lastEventDate = events.reduce((max, e) => {
    const latest = e.end && e.end > e.start ? e.end : e.start;
    return latest > max ? latest : max;
  }, day(patient.birthDate) ?? '');

  return {
    id: patient.id ?? 'unknown',
    name: humanName([...(name?.given ?? []), name?.family ?? ''].join(' ')),
    gender: typeof patient.gender === 'string' ? patient.gender : 'unknown',
    birthDate: day(patient.birthDate) ?? '',
    deceasedDate,
    city: address?.city,
    disorders,
    counts,
    lastActivity: deceasedDate && deceasedDate > lastEventDate ? deceasedDate : lastEventDate,
    events,
    resourceCounts,
  };
}
