export type EventStatus = 'PROPOSED' | 'CONFIRMED';

export type ResolutionMode = 'AUTOMATIC' | 'MANUAL';

export interface VotingConfig {
  votingCutoff: string;
  responseOptions: string[];
  resolutionMode: ResolutionMode;
  membersCanAddDates: boolean;
}

export interface EventSummary {
  id: number;
  title: string;
  description: string | null;
  status: EventStatus;
  location: string | null;
  allDay: boolean;
  startTime: string | null;
  endTime: string | null;
  createdById: number;
  createdByName: string;
  createdAt: string;
  votingConfig: VotingConfig | null;
}

export interface CreateEventRequest {
  title: string;
  description?: string | null;
  location?: string | null;
  allDay?: boolean;
  startTime?: string | null;
  endTime?: string | null;
  votingConfig?: VotingConfig;
}
