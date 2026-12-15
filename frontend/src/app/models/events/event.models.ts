export type EventStatus = 'PROPOSED' | 'CONFIRMED';

export type ResolutionMode = 'AUTOMATIC' | 'MANUAL';

export interface VotingConfig {
  votingCutoff: string;
  responseOptions: string[];
  responseOptionIds?: number[];
  resolutionMode: ResolutionMode;
  membersCanAddDates: boolean;
}

export interface EventDateVote {
  memberId: number;
  memberName: string;
  optionId: number;
}

export interface EventDate {
  id: number;
  date: string;
  addedByName: string | null;
  votes?: EventDateVote[] | null;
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
  dates: EventDate[];
  defaultDateId: number | null;
  confirmedDateId: number | null;
}

export interface CreateEventRequest {
  title: string;
  description?: string | null;
  location?: string | null;
  allDay?: boolean;
  startTime?: string | null;
  endTime?: string | null;
  dates?: string[];
  defaultDate?: string | null;
  votingConfig?: VotingConfig;
}

export interface AddEventDateRequest {
  date: string;
}

export interface CastVoteRequest {
  optionId: number;
}
