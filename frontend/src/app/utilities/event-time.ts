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

export function formatVotingCutoff(cutoff: string): string {
  const date = new Date(cutoff);
  if (Number.isNaN(date.getTime())) {
    return cutoff;
  }
  return date.toLocaleString([], {
    weekday: 'short',
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: 'numeric',
    minute: '2-digit'
  });
}
