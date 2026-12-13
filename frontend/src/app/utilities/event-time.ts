import {EventSummary} from '../models/events/event.models';

export function formatTimeOfDay(value: string | null): string {
  return value ? value.slice(0, 5) : '';
}

export function formatEventTime(event: Pick<EventSummary, 'allDay' | 'startTime' | 'endTime'>): string {
  if (event.allDay) {
    return 'All day';
  }

  const start = formatTimeOfDay(event.startTime);
  const end = formatTimeOfDay(event.endTime);

  if (start && end) {
    return `${start} – ${end}`;
  }
  return start;
}
