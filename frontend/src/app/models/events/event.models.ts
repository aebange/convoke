export type EventStatus = 'PROPOSED' | 'CONFIRMED';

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
}

export interface CreateEventRequest {
  title: string;
  description?: string | null;
  location?: string | null;
  allDay?: boolean;
  startTime?: string | null;
  endTime?: string | null;
}
