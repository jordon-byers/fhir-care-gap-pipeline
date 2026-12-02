import type { PatientHeader } from './fhir/types.ts';
import { ageAt, toMs } from './timeline/layout.ts';

/** "age 64", or "died 1981 at 65". Living ages are as of the record's last activity. */
export function describeAge(p: PatientHeader): string {
  const birth = toMs(p.birthDate);
  return p.deceasedDate
    ? `died ${p.deceasedDate.slice(0, 4)} at ${ageAt(birth, toMs(p.deceasedDate))}`
    : `age ${ageAt(birth, toMs(p.lastActivity))}`;
}
