import { describe, expect, it } from 'vitest';
import { humanName, semanticTag, summarizeBundle, withoutTag } from './summarize.ts';

// A trimmed Synthea-shaped bundle: field names match real Synthea R4 output.
const bundle = {
  resourceType: 'Bundle',
  type: 'transaction',
  entry: [
    {
      fullUrl: 'urn:uuid:p1',
      resource: {
        resourceType: 'Patient',
        id: 'p1',
        name: [{ given: ['Anibal829'], family: 'Bergstrom287' }],
        gender: 'male',
        birthDate: '1962-03-14',
        address: [{ city: 'Boston' }],
      },
    },
    {
      resource: {
        resourceType: 'Encounter',
        class: { code: 'AMB' },
        type: [{ text: 'General examination of patient (procedure)' }],
        period: { start: '2020-01-05T09:00:00-05:00', end: '2020-01-05T09:30:00-05:00' },
      },
    },
    {
      resource: {
        resourceType: 'Condition',
        code: { coding: [{ code: '44054006', display: 'Diabetes mellitus type 2 (disorder)' }] },
        onsetDateTime: '2015-08-02T09:33:12-04:00',
      },
    },
    {
      resource: {
        resourceType: 'Condition',
        code: { text: 'Full-time employment (finding)' },
        onsetDateTime: '1985-01-01T00:00:00-05:00',
        abatementDateTime: '1990-01-01T00:00:00-05:00',
      },
    },
    { fullUrl: 'urn:uuid:m1', resource: { resourceType: 'Medication', code: { text: 'Metformin 500 MG' } } },
    { resource: { resourceType: 'MedicationRequest', authoredOn: '2016-01-01', medicationReference: { reference: 'urn:uuid:m1' } } },
    {
      resource: {
        resourceType: 'Procedure',
        code: { coding: [{ code: '73761001', display: 'Colonoscopy' }] },
        performedPeriod: { start: '2019-06-01T10:00:00-04:00', end: '2019-06-01T11:00:00-04:00' },
      },
    },
    {
      resource: {
        resourceType: 'Observation',
        id: 'o1',
        category: [{ coding: [{ code: 'laboratory' }] }],
        code: { coding: [{ code: '4548-4', display: 'Hemoglobin A1c' }] },
        effectiveDateTime: '2025-11-20T09:33:12-05:00',
        valueQuantity: { value: 7.4123, unit: '%' },
      },
    },
    { resource: { resourceType: 'Claim' } },
  ],
};

describe('summarizeBundle', () => {
  const summary = summarizeBundle(bundle)!;

  it('builds the patient header with Synthea digits stripped from names', () => {
    expect(summary.name).toBe('Anibal Bergstrom');
    expect(summary.birthDate).toBe('1962-03-14');
    expect(summary.city).toBe('Boston');
  });

  it('reads Procedure dates from performedPeriod, as Synthea writes them', () => {
    const procedure = summary.events.find((e) => e.kind === 'procedure')!;
    expect(procedure.start).toBe('2019-06-01');
    expect(procedure.display).toBe('Colonoscopy');
  });

  it('separates disorders from findings via the SNOMED semantic tag', () => {
    expect(summary.disorders).toEqual(['Diabetes mellitus type 2']);
    const employment = summary.events.find((e) => e.display === 'Full-time employment')!;
    expect(employment.category).toBe('finding');
    expect(employment.end).toBe('1990-01-01');
  });

  it('resolves medicationReference to the Medication in the bundle', () => {
    expect(summary.events.find((e) => e.kind === 'medication')!.display).toBe('Metformin 500 MG');
  });

  it('renders observation values with units and sorts events chronologically', () => {
    expect(summary.events.find((e) => e.kind === 'observation')!.value).toBe('7.41 %');
    const starts = summary.events.map((e) => e.start);
    expect(starts).toEqual([...starts].sort());
  });

  it('keeps a FHIR reference to each source record, when it has an id', () => {
    expect(summary.events.find((e) => e.kind === 'observation')!.ref).toBe('Observation/o1');
    expect(summary.events.find((e) => e.kind === 'procedure')!.ref).toBeUndefined();
  });

  it('counts every resource type, including ones the timeline skips', () => {
    expect(summary.resourceCounts.Claim).toBe(1);
    expect(summary.counts.condition).toBe(2);
  });

  it('returns null for non-patient bundles (hospital/practitioner directories)', () => {
    expect(summarizeBundle({ resourceType: 'Bundle', entry: [{ resource: { resourceType: 'Organization' } }] })).toBeNull();
  });
});

describe('display helpers', () => {
  it('parses and strips SNOMED semantic tags', () => {
    expect(semanticTag('Prediabetes (finding)')).toBe('finding');
    expect(withoutTag('Prediabetes (finding)')).toBe('Prediabetes');
    expect(semanticTag('Hemoglobin A1c')).toBeUndefined();
  });

  it('strips Synthea name digits', () => {
    expect(humanName('Mrs. Tomi599 Fahey393')).toBe('Mrs. Tomi Fahey');
  });
});
