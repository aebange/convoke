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

function quantify(count: number, unit: string): string {
  return `${count} ${unit}${count === 1 ? '' : 's'}`;
}

function relativeSpan(seconds: number): string {
  if (seconds < 60) {
    return 'less than a minute';
  }
  const minutes = seconds / 60;
  if (minutes < 60) {
    const rounded = Math.max(1, Math.round(minutes));
    if (rounded < 60) {
      return quantify(rounded, 'minute');
    }
  }
  const hours = seconds / 3600;
  if (hours < 24) {
    const rounded = Math.max(1, Math.round(hours));
    if (rounded < 24) {
      return quantify(rounded, 'hour');
    }
  }
  return quantify(Math.max(1, Math.round(seconds / 86400)), 'day');
}

export function formatVotingCutoff(
  cutoff: string,
  now: Date = new Date(),
  closedAt: string | null = null
): string {
  const cutoffDate = new Date(cutoff);
  const confirmedDate = closedAt ? new Date(closedAt) : null;
  let target = cutoffDate;
  if (confirmedDate !== null
      && !Number.isNaN(confirmedDate.getTime())
      && (Number.isNaN(cutoffDate.getTime())
        || confirmedDate.getTime() < cutoffDate.getTime())) {
    target = confirmedDate;
  }
  if (Number.isNaN(target.getTime())) {
    return `Voting closes ${cutoff}`;
  }
  const diffMs = target.getTime() - now.getTime();
  const seconds = Math.abs(diffMs) / 1000;
  if (diffMs > 0) {
    return `Voting closes in ${relativeSpan(seconds)}`;
  }
  if (seconds < 60) {
    return 'Voting closed just now';
  }
  return `Voting closed ${relativeSpan(seconds)} ago`;
}
