import {EventDate, EventSummary} from '../models/events/event.models';

const WEEKDAY_LABELS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const MONTH_LABELS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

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

export function formatEventDate(value: string | null | undefined): string {
  if (!value) {
    return '';
  }
  const dateText = value.slice(0, 10);
  const parts = dateText.split('-').map(Number);
  if (parts.length !== 3 || parts.some(part => Number.isNaN(part))) {
    return dateText;
  }
  const date = new Date(parts[0], parts[1] - 1, parts[2]);
  return `${WEEKDAY_LABELS[date.getDay()]} ${date.getDate()} ${MONTH_LABELS[date.getMonth()]} ${date.getFullYear()}`;
}

export function formatEventDateAndTime(
  event: Pick<EventSummary, 'allDay' | 'startTime' | 'endTime'>,
  date: string | null | undefined
): string {
  if (!date) {
    return '';
  }
  const dateLabel = formatEventDate(date);
  const timeLabel = formatEventTime(event);
  return timeLabel ? `${dateLabel} · ${timeLabel}` : dateLabel;
}

export function findConfirmedDate(event: Pick<EventSummary, 'dates' | 'confirmedDateId'>): EventDate | null {
  if (event.confirmedDateId !== null) {
    const match = event.dates.find(date => date.id === event.confirmedDateId);
    if (match) {
      return match;
    }
  }
  return event.dates.length === 1 ? event.dates[0] : null;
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
