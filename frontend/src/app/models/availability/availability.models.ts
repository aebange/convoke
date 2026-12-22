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
  endDate: string | null;
  endDayOfWeek: number | null;
  timeZone: string | null;
}

export interface SaveAvailability {
  kind: AvailabilityKind;
  status?: AvailabilityStatus;
  date?: string | null;
  dayOfWeek?: number | null;
  startTime?: string | null;
  endTime?: string | null;
}

export type AvailabilityDayStatus = 'FREE' | 'BUSY' | 'PARTIAL' | 'NONE';

export interface SummaryWindow {
  startTime: string | null;
  endTime: string | null;
  status: AvailabilityStatus;
}

export interface SummaryDay {
  date: string;
  status: AvailabilityDayStatus;
  windows: SummaryWindow[];
}

export interface SummaryMember {
  memberId: number;
  displayName: string;
  days: SummaryDay[];
}

export interface AvailabilitySummary {
  from: string;
  to: string;
  members: SummaryMember[];
}
