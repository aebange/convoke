import {EventDate, EventSummary} from '../models/events/event.models';

const WEEKDAY_LABELS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const MONTH_LABELS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const DAY_MS = 24 * 60 * 60 * 1000;

interface WallParts {
  year: number;
  month: number;
  day: number;
  hour: number;
  minute: number;
  second: number;
}

export interface ConvertedEventTime {
  date: string;
  time: string;
}

type EventTimeSource = Pick<EventSummary, 'allDay' | 'startTime' | 'endTime' | 'timeZone'>
  & {dates?: EventDate[] | null};

const formatters = new Map<string, Intl.DateTimeFormat>();

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

function formatterFor(zone: string): Intl.DateTimeFormat {
  const cached = formatters.get(zone);
  if (cached) {
    return cached;
  }
  const formatter = new Intl.DateTimeFormat('en-US', {
    timeZone: zone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23'
  });
  formatters.set(zone, formatter);
  return formatter;
}

function wallParts(zone: string, instant: number): WallParts {
  const parts = formatterFor(zone).formatToParts(new Date(instant));
  const values: Record<string, string> = {};
  for (const part of parts) {
    if (part.type !== 'literal') {
      values[part.type] = part.value;
    }
  }
  const hour = Number(values['hour']) === 24 ? 0 : Number(values['hour']);
  return {
    year: Number(values['year']),
    month: Number(values['month']),
    day: Number(values['day']),
    hour,
    minute: Number(values['minute']),
    second: Number(values['second'])
  };
}

function wallTimeMs(parts: WallParts, millisecond = 0): number {
  return Date.UTC(parts.year, parts.month - 1, parts.day, parts.hour, parts.minute,
    parts.second, millisecond);
}

function offsetAt(zone: string, instant: number): number {
  const aligned = Math.floor(instant / 1000) * 1000;
  return wallTimeMs(wallParts(zone, aligned)) - aligned;
}

function parseDateValue(value: string): Pick<WallParts, 'year' | 'month' | 'day'> | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value.trim());
  if (!match) {
    return null;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const check = new Date(Date.UTC(year, month - 1, day));
  if (check.getUTCFullYear() !== year || check.getUTCMonth() !== month - 1
      || check.getUTCDate() !== day) {
    return null;
  }
  return {year, month, day};
}

function parseTimeValue(value: string): Pick<WallParts, 'hour' | 'minute' | 'second'> | null {
  const match = /^(\d{2}):(\d{2})(?::(\d{2}))?$/.exec(value.trim());
  if (!match) {
    return null;
  }
  const hour = Number(match[1]);
  const minute = Number(match[2]);
  const second = match[3] !== undefined ? Number(match[3]) : 0;
  if (hour > 23 || minute > 59 || second > 59) {
    return null;
  }
  return {hour, minute, second};
}

// Converts a wall-clock date and time in a zone to a UTC instant. Overlaps resolve to the
// earliest valid instant and nonexistent (DST gap) times shift forward by the gap. Without
// an explicit rule, both iterations are deterministic across engines.
function instantForWallTime(zone: string, date: Pick<WallParts, 'year' | 'month' | 'day'>,
                            time: Pick<WallParts, 'hour' | 'minute' | 'second'>): number {
  const target = Date.UTC(date.year, date.month - 1, date.day,
    time.hour, time.minute, time.second);
  const sampleOffsets = Array.from(new Set(
    [target - DAY_MS, target, target + DAY_MS]
      .map(instant => offsetAt(zone, instant))
  ));
  const candidates = sampleOffsets.map(offset => {
    const instant = target - offset;
    const wall = wallTimeMs(wallParts(zone, Math.floor(instant / 1000) * 1000));
    return {instant, wall};
  });
  const valid = candidates.filter(candidate => candidate.wall === target)
    .map(candidate => candidate.instant)
    .sort((left, right) => left - right);
  if (valid.length > 0) {
    return Math.floor(valid[0] / 1000) * 1000;
  }
  const forward = candidates
    .filter(candidate => candidate.wall > target)
    .sort((left, right) => left.wall - right.wall)[0];
  if (forward) {
    return Math.floor(forward.instant / 1000) * 1000;
  }
  const past = candidates
    .filter(candidate => candidate.wall < target)
    .sort((left, right) => right.wall - left.wall)[0];
  return past ? Math.floor(past.instant / 1000) * 1000 : target;
}

function formatDateParts(parts: Pick<WallParts, 'year' | 'month' | 'day'>): string {
  return `${String(parts.year).padStart(4, '0')}-${pad2(parts.month)}-${pad2(parts.day)}`;
}

export function convertEventTime(
  date: string | null | undefined,
  time: string | null | undefined,
  fromZone: string | null | undefined,
  toZone: string | null | undefined
): ConvertedEventTime | null {
  if (typeof date !== 'string' || typeof time !== 'string' || !fromZone || !toZone) {
    return null;
  }
  const parsedDate = parseDateValue(date);
  const parsedTime = parseTimeValue(time);
  if (!parsedDate || !parsedTime) {
    return null;
  }
  try {
    const instant = instantForWallTime(fromZone, parsedDate, parsedTime);
    const converted = wallParts(toZone, instant);
    return {
      date: formatDateParts(converted),
      time: `${pad2(converted.hour)}:${pad2(converted.minute)}`
    };
  } catch {
    return null;
  }
}

export function cutoffDateTimeFor(
  dateValue: string,
  timeValue: string,
  zone: string | null | undefined
): Date | null {
  if (!zone) {
    return null;
  }
  const parsedDate = parseDateValue(dateValue);
  if (!parsedDate) {
    return null;
  }
  const trimmedTime = timeValue.trim();
  const endOfDay = trimmedTime.length === 0;
  const parsedTime = endOfDay
    ? {hour: 23, minute: 59, second: 59}
    : parseTimeValue(trimmedTime);
  if (!parsedTime) {
    return null;
  }
  try {
    const instant = instantForWallTime(zone, parsedDate, parsedTime);
    return new Date(instant + (endOfDay ? 999 : 0));
  } catch {
    return null;
  }
}

export function dateValueInZone(instant: Date | string, zone: string | null | undefined): string {
  const millis = typeof instant === 'string' ? new Date(instant).getTime() : instant.getTime();
  if (Number.isNaN(millis) || !zone) {
    return '';
  }
  try {
    return formatDateParts(wallParts(zone, millis));
  } catch {
    return '';
  }
}

export function timeValueInZone(instant: Date | string, zone: string | null | undefined): string {
  const millis = typeof instant === 'string' ? new Date(instant).getTime() : instant.getTime();
  if (Number.isNaN(millis) || !zone) {
    return '';
  }
  try {
    const parts = wallParts(zone, millis);
    return `${pad2(parts.hour)}:${pad2(parts.minute)}`;
  } catch {
    return '';
  }
}

export function formatTimeOfDay(value: string | null): string {
  return value ? value.slice(0, 5) : '';
}

function formatClockHourMinute(hour24: number, minute: number): string {
  const period = hour24 >= 12 ? 'PM' : 'AM';
  const hour12 = hour24 % 12 === 0 ? 12 : hour24 % 12;
  return `${hour12}:${pad2(minute)} ${period}`;
}

export function formatClockTime(value: string | null | undefined): string {
  if (!value) {
    return '';
  }
  const trimmed = value.trim();
  const match = /^(\d{1,2}):(\d{2})(?::(\d{2}))?$/.exec(trimmed);
  if (!match) {
    return trimmed;
  }
  const hour = Number(match[1]);
  const minute = Number(match[2]);
  const second = match[3] !== undefined ? Number(match[3]) : 0;
  if (hour > 23 || minute > 59 || second > 59) {
    return trimmed;
  }
  if (hour === 23 && minute === 59 && second === 59) {
    return 'midnight';
  }
  return formatClockHourMinute(hour, minute);
}

export function formatEventTime(
  event: EventTimeSource,
  viewerZone?: string | null,
  date?: string | null
): string {
  if (event.allDay) {
    return 'All day';
  }

  const rawStart = formatTimeOfDay(event.startTime);
  const rawEnd = formatTimeOfDay(event.endTime);
  const displayRange = (start: string, end: string): string => {
    const formattedStart = formatClockTime(start);
    const formattedEnd = formatClockTime(end);
    return formattedStart && formattedEnd
      ? `${formattedStart} – ${formattedEnd}`
      : formattedStart;
  };
  const fallback = displayRange(rawStart, rawEnd);

  if (!viewerZone || !event.timeZone || !rawStart) {
    return fallback;
  }

  const referenceDate = date ?? event.dates?.[0]?.date
    ?? new Date().toISOString().slice(0, 10);
  const start = convertEventTime(referenceDate, rawStart, event.timeZone, viewerZone);
  if (!start) {
    return fallback;
  }
  const end = rawEnd
    ? convertEventTime(referenceDate, rawEnd, event.timeZone, viewerZone)
    : null;
  return displayRange(start.time, end ? end.time : '');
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
  event: EventTimeSource,
  date: string | null | undefined,
  viewerZone?: string | null
): string {
  if (!date) {
    return '';
  }
  if (!event.allDay && viewerZone && event.timeZone && event.startTime) {
    const start = convertEventTime(date, formatTimeOfDay(event.startTime),
      event.timeZone, viewerZone);
    if (start) {
      const timeLabel = formatEventTime(event, viewerZone, date);
      return `${formatEventDate(start.date)} · ${timeLabel}`;
    }
  }
  const dateLabel = formatEventDate(date);
  const timeLabel = formatEventTime(event, viewerZone, date);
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

function absoluteLabelFromParts(parts: WallParts): string {
  const weekday = new Date(Date.UTC(parts.year, parts.month - 1, parts.day)).getUTCDay();
  return `${WEEKDAY_LABELS[weekday]} ${parts.day} ${MONTH_LABELS[parts.month - 1]} `
    + `${parts.year}, ${formatClockHourMinute(parts.hour, parts.minute)}`;
}

export function formatVotingCutoffAbsolute(
  cutoff: string,
  viewerZone: string | null | undefined
): string {
  const millis = new Date(cutoff).getTime();
  if (Number.isNaN(millis)) {
    return '';
  }
  if (viewerZone) {
    try {
      return absoluteLabelFromParts(wallParts(viewerZone, millis));
    } catch {
      // Fall through to the browser zone if the stored zone cannot be formatted.
    }
  }
  const local = new Date(millis);
  return absoluteLabelFromParts({
    year: local.getFullYear(),
    month: local.getMonth() + 1,
    day: local.getDate(),
    hour: local.getHours(),
    minute: local.getMinutes(),
    second: local.getSeconds()
  });
}
