import {
  AvailabilityDayStatus,
  AvailabilitySummary,
  SummaryWindow
} from '../models/availability/availability.models';
import {EventSummary} from '../models/events/event.models';
import {todayDateValue} from './event-dates';
import {
  convertEventTime,
  findConfirmedDate,
  formatClockTime,
  formatTimeOfDay
} from './event-time';

const DAY_MS = 24 * 60 * 60 * 1000;

export interface CalendarDay {
  date: string;
  day: number;
  inMonth: boolean;
  isToday: boolean;
  isPast: boolean;
}

export interface CalendarEventEntry {
  id: number;
  title: string;
  tentative: boolean;
  timeLabel: string;
}

export interface DayAvailabilityMember {
  displayName: string;
  status: AvailabilityDayStatus;
  windows: SummaryWindow[];
}

export interface DayAvailability {
  free: number;
  partial: number;
  busy: number;
  unknown: number;
  total: number;
  members: DayAvailabilityMember[];
}

interface PendingEventEntry {
  date: string;
  entry: CalendarEventEntry;
  allDay: boolean;
  sortTime: string;
}

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

function dateValueFromUtc(date: Date): string {
  return `${String(date.getUTCFullYear()).padStart(4, '0')}-${pad2(date.getUTCMonth() + 1)}-${pad2(date.getUTCDate())}`;
}

export function buildMonthGrid(
  year: number,
  month: number,
  today: string = todayDateValue()
): CalendarDay[] {
  const firstDayUtc = Date.UTC(year, month - 1, 1);
  const firstDay = new Date(firstDayUtc);
  const firstWeekday = firstDay.getUTCDay();
  const daysInMonth = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const weekCount = Math.max(5, Math.ceil((firstWeekday + daysInMonth) / 7));
  const gridStartUtc = firstDayUtc - firstWeekday * DAY_MS;
  const cells: CalendarDay[] = [];

  for (let index = 0; index < weekCount * 7; index++) {
    const current = new Date(gridStartUtc + index * DAY_MS);
    const date = dateValueFromUtc(current);
    cells.push({
      date,
      day: current.getUTCDate(),
      inMonth: current.getUTCMonth() === month - 1 && current.getUTCFullYear() === year,
      isToday: date === today,
      isPast: date < today
    });
  }

  return cells;
}

export function gridRange(grid: CalendarDay[]): {from: string, to: string} {
  if (grid.length === 0) {
    return {from: '', to: ''};
  }
  return {from: grid[0].date, to: grid[grid.length - 1].date};
}

export function eventsByDay(
  events: EventSummary[],
  viewerZone: string | null | undefined
): Record<string, CalendarEventEntry[]> {
  const pending: Record<string, PendingEventEntry[]> = {};

  const add = (entry: PendingEventEntry): void => {
    if (!pending[entry.date]) {
      pending[entry.date] = [];
    }
    pending[entry.date].push(entry);
  };

  const occurrenceFor = (
    event: EventSummary,
    storedDate: string,
    tentative: boolean
  ): PendingEventEntry => {
    if (event.allDay) {
      return {
        date: storedDate,
        entry: {
          id: event.id,
          title: event.title,
          tentative,
          timeLabel: 'All day'
        },
        allDay: true,
        sortTime: ''
      };
    }

    let date = storedDate;
    let time24 = formatTimeOfDay(event.startTime);
    const converted = convertEventTime(
      storedDate,
      event.startTime,
      event.timeZone,
      viewerZone
    );
    if (converted) {
      date = converted.date;
      time24 = converted.time;
    }

    return {
      date,
      entry: {
        id: event.id,
        title: event.title,
        tentative,
        timeLabel: formatClockTime(time24)
      },
      allDay: false,
      sortTime: time24
    };
  };

  for (const event of events) {
    if (event.archived || event.status === 'CANCELLED') {
      continue;
    }
    if (event.status === 'CONFIRMED') {
      const confirmed = findConfirmedDate(event);
      if (confirmed) {
        add(occurrenceFor(event, confirmed.date, false));
      }
      continue;
    }
    if (event.status === 'PROPOSED') {
      const seenDates = new Set<string>();
      for (const candidate of event.dates) {
        if (seenDates.has(candidate.date)) {
          continue;
        }
        seenDates.add(candidate.date);
        add(occurrenceFor(event, candidate.date, true));
      }
    }
  }

  const result: Record<string, CalendarEventEntry[]> = {};
  for (const date of Object.keys(pending)) {
    const sorted = [...pending[date]].sort((left, right) => {
      if (left.allDay !== right.allDay) {
        return left.allDay ? -1 : 1;
      }
      const timeOrder = left.sortTime.localeCompare(right.sortTime);
      if (timeOrder !== 0) {
        return timeOrder;
      }
      return left.entry.id - right.entry.id;
    });
    result[date] = sorted.map(item => item.entry);
  }
  return result;
}

export function emptyAvailabilityDay(): DayAvailability {
  return {
    free: 0,
    partial: 0,
    busy: 0,
    unknown: 0,
    total: 0,
    members: []
  };
}

export function availabilityByDay(
  summary: AvailabilitySummary
): Record<string, DayAvailability> {
  const result: Record<string, DayAvailability> = {};

  for (const member of summary.members) {
    for (const day of member.days) {
      let aggregate = result[day.date];
      if (!aggregate) {
        aggregate = emptyAvailabilityDay();
        result[day.date] = aggregate;
      }
      aggregate.total += 1;
      switch (day.status) {
        case 'FREE':
          aggregate.free += 1;
          break;
        case 'PARTIAL':
          aggregate.partial += 1;
          break;
        case 'BUSY':
          aggregate.busy += 1;
          break;
        default:
          aggregate.unknown += 1;
          break;
      }
      aggregate.members.push({
        displayName: member.displayName,
        status: day.status,
        windows: day.windows ?? []
      });
    }
  }

  return result;
}

export function availabilityForDay(
  byDay: Record<string, DayAvailability>,
  date: string
): DayAvailability {
  return byDay[date] ?? emptyAvailabilityDay();
}
