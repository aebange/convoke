export type AvailabilityKind = 'DAY' | 'BLOCK' | 'WEEKLY';

export type AvailabilityStatus = 'FREE' | 'BUSY';

export interface AvailabilityEntry {
  id: number;
  memberId: number;
  displayName: string;
  kind: AvailabilityKind;
  status: AvailabilityStatus;
  date: string | null;
  dayOfWeek: number | null;
  startTime: string | null;
  endTime: string | null;
}

export interface SaveAvailability {
  kind: AvailabilityKind;
  status?: AvailabilityStatus;
  date?: string | null;
  dayOfWeek?: number | null;
  startTime?: string | null;
  endTime?: string | null;
}
