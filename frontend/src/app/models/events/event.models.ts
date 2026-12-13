export type EventStatus = 'PROPOSED' | 'CONFIRMED';

export interface EventSummary {
  id: number;
  title: string;
  description: string | null;
  status: EventStatus;
  createdById: number;
  createdByName: string;
  createdAt: string;
}

export interface CreateEventRequest {
  title: string;
  description?: string | null;
}
