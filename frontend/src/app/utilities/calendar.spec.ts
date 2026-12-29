import {
  availabilityByDay,
  availabilityForDay,
  buildMonthGrid,
  emptyAvailabilityDay,
  eventsByDay,
  gridRange
} from './calendar';
import {EventSummary} from '../models/events/event.models';
import {
  AvailabilityDayStatus,
  AvailabilitySummary,
  SummaryDay,
  SummaryWindow
} from '../models/availability/availability.models';

function makeEvent(overrides: Partial<EventSummary> = {}): EventSummary {
  return {
    id: 1,
    title: 'Games night',
    description: null,
    status: 'PROPOSED',
    location: null,
    allDay: true,
    startTime: null,
    endTime: null,
    timeZone: 'UTC',
    createdById: 5,
    createdByName: 'Alice',
    createdAt: '2026-12-01T10:00:00',
    votingConfig: null,
    dates: [],
    defaultDateId: null,
    confirmedDateId: null,
    confirmedAt: null,
    resolutionMethod: null,
    leadingDateId: null,
    cancelledAt: null,
    cancelledBy: null,
    archived: false,
    rsvps: [],
    ...overrides
  };
}

function dayCount(from: string, to: string): number {
  const start = new Date(Date.parse(`${from}T00:00:00Z`)).getTime();
  const end = new Date(Date.parse(`${to}T00:00:00Z`)).getTime();
  return Math.round((end - start) / (24 * 60 * 60 * 1000)) + 1;
}

describe('buildMonthGrid', () => {
  it('builds a five-week grid for December 2026 starting on Sunday', () => {
    const grid = buildMonthGrid(2026, 12, '2026-12-22');

    expect(grid.length).toBe(35);
    expect(grid[0].date).toBe('2026-11-29');
    expect(grid[0].inMonth).toBeFalse();
    expect(grid[6].date).toBe('2026-12-05');
    const decemberFirst = grid.find(cell => cell.date === '2026-12-01');
    expect(decemberFirst?.inMonth).toBeTrue();
    expect(decemberFirst?.day).toBe(1);
    expect(grid[grid.length - 1].date).toBe('2027-01-02');
  });

  it('flags today and past days without timezone drift', () => {
    const grid = buildMonthGrid(2026, 12, '2026-12-22');

    const todayCell = grid.find(cell => cell.date === '2026-12-22');
    expect(todayCell?.isToday).toBeTrue();
    expect(todayCell?.isPast).toBeFalse();

    const before = grid.find(cell => cell.date === '2026-12-21');
    expect(before?.isToday).toBeFalse();
    expect(before?.isPast).toBeTrue();

    const after = grid.find(cell => cell.date === '2026-12-23');
    expect(after?.isToday).toBeFalse();
    expect(after?.isPast).toBeFalse();

    expect(grid.filter(cell => cell.isToday).length).toBe(1);
  });

  it('builds a six-week grid for a month that spills into another week', () => {
    const grid = buildMonthGrid(2026, 8, '2026-08-01');

    expect(grid.length).toBe(42);
    expect(grid[0].date).toBe('2026-07-26');
    expect(grid[0].inMonth).toBeFalse();
    expect(grid[grid.length - 1].date).toBe('2026-09-05');
  });

  it('includes the leap day in February 2024', () => {
    const grid = buildMonthGrid(2024, 2, '2024-02-10');

    expect(grid.length % 7).toBe(0);
    expect(grid.length === 35 || grid.length === 42).toBeTrue();
    expect(grid[0].date).toBe('2024-01-28');
    const leapDay = grid.find(cell => cell.date === '2024-02-29');
    expect(leapDay?.inMonth).toBeTrue();
    expect(leapDay?.day).toBe(29);
    expect(grid.some(cell => cell.date === '2024-02-30')).toBeFalse();
    expect(grid[grid.length - 1].date).toBe('2024-03-02');
  });

  it('handles year boundaries on both sides', () => {
    const january = buildMonthGrid(2026, 1, '2026-01-15');
    expect(january[0].date).toBe('2025-12-28');
    expect(january[0].inMonth).toBeFalse();
    expect(january[january.length - 1].date).toBe('2026-01-31');

    const december = buildMonthGrid(2026, 12, '2026-12-15');
    expect(december[0].date).toBe('2026-11-29');
    expect(december[december.length - 1].date).toBe('2027-01-02');
    expect(december[december.length - 1].inMonth).toBeFalse();
  });

  it('always returns between 5 and 6 full weeks and a range of at most 42 days', () => {
    for (const month of [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]) {
      const grid = buildMonthGrid(2026, month, '2026-06-15');
      expect(grid.length % 7).toBe(0);
      expect(grid.length >= 35 && grid.length <= 42).toBeTrue();
      const range = gridRange(grid);
      expect(range.from).toBe(grid[0].date);
      expect(range.to).toBe(grid[grid.length - 1].date);
      expect(dayCount(range.from, range.to)).toBe(grid.length);
      expect(dayCount(range.from, range.to)).toBeLessThanOrEqual(42);
    }
  });
});

describe('eventsByDay', () => {
  it('places a confirmed event on its confirmed date', () => {
    const confirmed = makeEvent({
      id: 10,
      title: 'Confirmed dinner',
      status: 'CONFIRMED',
      allDay: true,
      dates: [
        {id: 1, date: '2026-12-20', addedByName: 'Alice', votes: []},
        {id: 2, date: '2026-12-24', addedByName: 'Alice', votes: []}
      ],
      confirmedDateId: 2
    });

    const byDay = eventsByDay([confirmed], 'UTC');

    expect(byDay['2026-12-20']).toBeUndefined();
    expect(byDay['2026-12-24'].length).toBe(1);
    expect(byDay['2026-12-24'][0]).toEqual({
      id: 10,
      title: 'Confirmed dinner',
      tentative: false,
      timeLabel: 'All day'
    });
  });

  it('places a proposed event on every candidate date as tentative', () => {
    const proposed = makeEvent({
      id: 11,
      title: 'Maybe brunch',
      status: 'PROPOSED',
      allDay: true,
      dates: [
        {id: 5, date: '2026-12-21', addedByName: 'Alice', votes: []},
        {id: 6, date: '2026-12-22', addedByName: 'Alice', votes: []}
      ]
    });

    const byDay = eventsByDay([proposed], 'UTC');

    expect(Object.keys(byDay).sort()).toEqual(['2026-12-21', '2026-12-22']);
    expect(byDay['2026-12-21'][0].tentative).toBeTrue();
    expect(byDay['2026-12-22'][0].tentative).toBeTrue();
    expect(byDay['2026-12-21'][0].title).toBe('Maybe brunch');
  });

  it('skips cancelled and archived events', () => {
    const cancelled = makeEvent({
      id: 12,
      title: 'Cancelled',
      status: 'CANCELLED',
      dates: [{id: 1, date: '2026-12-23', addedByName: 'Alice', votes: []}]
    });
    const archived = makeEvent({
      id: 13,
      title: 'Archived',
      status: 'CONFIRMED',
      archived: true,
      dates: [{id: 2, date: '2026-12-23', addedByName: 'Alice', votes: []}],
      confirmedDateId: 2
    });
    const active = makeEvent({
      id: 14,
      title: 'Active',
      status: 'CONFIRMED',
      archived: false,
      dates: [{id: 3, date: '2026-12-23', addedByName: 'Alice', votes: []}],
      confirmedDateId: 3
    });

    const byDay = eventsByDay([cancelled, archived, active], 'UTC');

    expect(byDay['2026-12-23'].length).toBe(1);
    expect(byDay['2026-12-23'][0].id).toBe(14);
  });

  it('moves a timed event to the shifted date when zone conversion crosses midnight', () => {
    const timed = makeEvent({
      id: 15,
      title: 'Late show',
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      dates: [{id: 7, date: '2026-01-15', addedByName: 'Alice', votes: []}],
      confirmedDateId: 7
    });

    const byDay = eventsByDay([timed], 'Europe/London');

    expect(byDay['2026-01-15']).toBeUndefined();
    expect(byDay['2026-01-16'].length).toBe(1);
    expect(byDay['2026-01-16'][0]).toEqual({
      id: 15,
      title: 'Late show',
      tentative: false,
      timeLabel: '12:30 AM'
    });
  });

  it('keeps an all-day event on its stored date for every viewer zone', () => {
    const allDay = makeEvent({
      id: 16,
      title: 'Birthday',
      status: 'CONFIRMED',
      allDay: true,
      timeZone: null,
      dates: [{id: 8, date: '2026-01-15', addedByName: 'Alice', votes: []}],
      confirmedDateId: 8
    });

    for (const zone of ['America/Los_Angeles', 'UTC', 'Asia/Tokyo']) {
      const byDay = eventsByDay([allDay], zone);
      expect(Object.keys(byDay)).toEqual(['2026-01-15']);
      expect(byDay['2026-01-15'][0].timeLabel).toBe('All day');
    }
  });

  it('sorts entries all-day first and then by time', () => {
    const allDay = makeEvent({
      id: 1,
      title: 'All day thing',
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 1, date: '2026-12-24', addedByName: 'Alice', votes: []}],
      confirmedDateId: 1
    });
    const evening = makeEvent({
      id: 2,
      title: 'Evening',
      status: 'PROPOSED',
      allDay: false,
      startTime: '18:00:00',
      timeZone: 'UTC',
      dates: [{id: 2, date: '2026-12-24', addedByName: 'Alice', votes: []}]
    });
    const morning = makeEvent({
      id: 3,
      title: 'Morning',
      status: 'CONFIRMED',
      allDay: false,
      startTime: '09:15:00',
      timeZone: 'UTC',
      dates: [{id: 3, date: '2026-12-24', addedByName: 'Alice', votes: []}],
      confirmedDateId: 3
    });

    const byDay = eventsByDay([evening, allDay, morning], 'UTC');

    expect(byDay['2026-12-24'].map(entry => entry.title))
      .toEqual(['All day thing', 'Morning', 'Evening']);
    expect(byDay['2026-12-24'].map(entry => entry.timeLabel))
      .toEqual(['All day', '9:15 AM', '6:00 PM']);
  });
});

describe('availabilityByDay', () => {
  function summaryDay(
    date: string,
    status: AvailabilityDayStatus,
    windows: SummaryWindow[] = []
  ): SummaryDay {
    return {date, status, windows};
  }

  function buildSummary(): AvailabilitySummary {
    return {
      from: '2026-12-24',
      to: '2026-12-25',
      members: [
        {
          memberId: 1,
          displayName: 'Alice',
          days: [
            summaryDay('2026-12-24', 'FREE'),
            summaryDay('2026-12-25', 'BUSY')
          ]
        },
        {
          memberId: 2,
          displayName: 'Bob',
          days: [
            summaryDay('2026-12-24', 'PARTIAL', [
              {startTime: '09:00:00', endTime: '12:00:00', status: 'BUSY'}
            ]),
            summaryDay('2026-12-25', 'FREE')
          ]
        },
        {
          memberId: 3,
          displayName: 'Cara',
          days: [
            summaryDay('2026-12-24', 'NONE'),
            summaryDay('2026-12-25', 'PARTIAL', [
              {startTime: '14:00:00', endTime: '17:00:00', status: 'FREE'}
            ])
          ]
        }
      ]
    };
  }

  it('counts FREE, PARTIAL, BUSY and NONE members per day', () => {
    const byDay = availabilityByDay(buildSummary());

    expect(byDay['2026-12-24']).toEqual(jasmine.objectContaining({
      free: 1,
      partial: 1,
      busy: 0,
      unknown: 1,
      total: 3
    }));
    expect(byDay['2026-12-25']).toEqual(jasmine.objectContaining({
      free: 1,
      partial: 1,
      busy: 1,
      unknown: 0,
      total: 3
    }));
  });

  it('keeps member names, statuses and windows for the detail panel', () => {
    const byDay = availabilityByDay(buildSummary());

    const members = byDay['2026-12-24'].members;
    expect(members.map(member => member.displayName)).toEqual(['Alice', 'Bob', 'Cara']);
    expect(members.map(member => member.status)).toEqual(['FREE', 'PARTIAL', 'NONE']);
    expect(members[1].windows).toEqual([
      {startTime: '09:00:00', endTime: '12:00:00', status: 'BUSY'}
    ]);
    expect(members[0].windows).toEqual([]);
  });

  it('returns an empty aggregate for a day with no data', () => {
    const byDay = availabilityByDay(buildSummary());

    expect(byDay['2026-12-26']).toBeUndefined();
    expect(availabilityForDay(byDay, '2026-12-26')).toEqual({
      free: 0,
      partial: 0,
      busy: 0,
      unknown: 0,
      total: 0,
      members: []
    });
    expect(availabilityForDay(byDay, '2026-12-24')).toBe(byDay['2026-12-24']);
    expect(emptyAvailabilityDay()).toEqual({
      free: 0,
      partial: 0,
      busy: 0,
      unknown: 0,
      total: 0,
      members: []
    });
  });
});
