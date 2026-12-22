export type EventStatus = 'PROPOSED' | 'CONFIRMED' | 'CANCELLED';

export type ResolutionMode = 'AUTOMATIC' | 'MANUAL';

export type ConsensusRule = 'MOST_VOTES' | 'ALL_YES';

export type TieBreak = 'EARLIEST' | 'LATEST';

export type ResolutionMethod = 'SINGLE_DATE' | 'CONSENSUS' | 'CUTOFF' | 'NO_VOTES' | 'NO_CONSENSUS' | 'MANUAL';

export type RsvpStatus = 'GOING' | 'MAYBE' | 'NOT_GOING';

export interface VotingConfig {
  votingCutoff: string;
  responseOptions: string[];
  responseOptionIds?: number[];
  resolutionMode: ResolutionMode;
  membersCanAddDates: boolean;
  consensusRule: ConsensusRule;
  earlyEndEnabled: boolean;
  tieBreak: TieBreak;
}

export interface EventDateVote {
  memberId: number;
  memberName: string;
  optionId: number;
}

export interface EventRsvp {
  memberId: number;
  memberName: string;
  status: RsvpStatus;
  guestCount: number;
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
  timeZone: string | null;
  createdById: number;
  createdByName: string;
  createdAt: string;
  votingConfig: VotingConfig | null;
  dates: EventDate[];
  defaultDateId: number | null;
  confirmedDateId: number | null;
  confirmedAt: string | null;
  resolutionMethod: ResolutionMethod | null;
  leadingDateId: number | null;
  cancelledAt: string | null;
  cancelledBy: string | null;
  archived: boolean;
  rsvps: EventRsvp[];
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

export interface UpdateEventRequest {
  title: string;
  description?: string | null;
  location?: string | null;
  allDay?: boolean;
  startTime?: string | null;
  endTime?: string | null;
  votingConfig?: VotingConfig;
  acknowledgeVoteReset?: boolean;
}

export interface AddEventDateRequest {
  date: string;
}

export interface CastVoteRequest {
  optionId: number;
}

export interface ConfirmEventDateRequest {
  dateId: number;
}

export interface SaveRsvpRequest {
  status: RsvpStatus;
  guestCount: number;
}
