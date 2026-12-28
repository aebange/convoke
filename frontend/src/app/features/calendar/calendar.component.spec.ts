import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {RouterTestingModule} from '@angular/router/testing';
import {BehaviorSubject, Observable, of, Subject, throwError} from 'rxjs';
import {CalendarComponent} from './calendar.component';
import {EventsService} from '../../services/events.service';
import {AvailabilityService} from '../../services/availability.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {ActiveMember} from '../../models/groups/group.models';
import {EventSummary} from '../../models/events/event.models';
import {
  AvailabilityDayStatus,
  AvailabilitySummary,
  SummaryWindow
} from '../../models/availability/availability.models';

interface MemberSpec {
  memberId: number;
  displayName: string;
  days?: Record<string, {status: AvailabilityDayStatus; windows?: SummaryWindow[]}>;
  defaultStatus?: AvailabilityDayStatus;
}

type SummarySource =
  | Observable<AvailabilitySummary>
  | ((from: Date | string, to: Date | string, viewerZone: string)
    => Observable<AvailabilitySummary>);

type EventsSource =
  | Observable<EventSummary[]>
  | (() => Observable<EventSummary[]>);

const TODAY = new Date(2026, 2, 10, 12, 0, 0);

const DEFAULT_MEMBERS: MemberSpec[] = [
  {memberId: 1, displayName: 'Alice', defaultStatus: 'FREE'},
  {memberId: 2, displayName: 'Bob', defaultStatus: 'NONE'}
];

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
    createdAt: '2026-03-01T10:00:00',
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

function dateValue(value: Date | string): string {
  if (typeof value === 'string') {
    return value.slice(0, 10);
  }
  const pad = (part: number): string => String(part).padStart(2, '0');
  return `${value.getFullYear()}-${pad(value.getMonth() + 1)}-${pad(value.getDate())}`;
}

function datesBetween(from: string, to: string): string[] {
  const result: string[] = [];
  let cursor = new Date(`${from}T00:00:00Z`).getTime();
  const end = new Date(`${to}T00:00:00Z`).getTime();
  const dayMs = 24 * 60 * 60 * 1000;
  while (cursor <= end && result.length < 400) {
    const date = new Date(cursor);
    result.push(
      `${date.getUTCFullYear()}-${String(date.getUTCMonth() + 1).padStart(2, '0')}-`
      + `${String(date.getUTCDate()).padStart(2, '0')}`
    );
    cursor += dayMs;
  }
  return result;
}

function buildSummary(
  from: Date | string,
  to: Date | string,
  members: MemberSpec[] = DEFAULT_MEMBERS
): AvailabilitySummary {
  const fromDate = dateValue(from);
  const toDate = dateValue(to);
  const dates = datesBetween(fromDate, toDate);
  return {
    from: fromDate,
    to: toDate,
    members: members.map(member => ({
      memberId: member.memberId,
      displayName: member.displayName,
      days: dates.map(date => {
        const override = member.days?.[date];
        if (override) {
          return {date, status: override.status, windows: override.windows ?? []};
        }
        return {date, status: member.defaultStatus ?? 'NONE', windows: []};
      })
    }))
  };
}

describe('CalendarComponent', () => {
  let fixture: ComponentFixture<CalendarComponent>;
  let eventsService: jasmine.SpyObj<EventsService>;
  let availabilityService: jasmine.SpyObj<AvailabilityService>;
  let activeMemberSubject: BehaviorSubject<ActiveMember | null>;

  beforeEach(() => {
    jasmine.clock().install();
    jasmine.clock().mockDate(TODAY);
  });

  afterEach(() => {
    jasmine.clock().uninstall();
  });

  function configure(
    events: EventsSource = of([]),
    summary: SummarySource = (from, to) => of(buildSummary(from, to)),
    claims: {groupName?: string; groupId?: number} | null = {groupName: 'MyGroup', groupId: 7},
    memberZone = 'UTC'
  ): void {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['list']);
    if (typeof events === 'function') {
      eventsService.list.and.callFake(() => events());
    } else {
      eventsService.list.and.returnValue(events);
    }

    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    if (typeof summary === 'function') {
      availabilityService.summary.and.callFake(
        (_groupName: string, from: Date | string, to: Date | string, viewerZone?: string) =>
          summary(from, to, viewerZone ?? memberZone)
      );
    } else {
      availabilityService.summary.and.returnValue(summary);
    }

    activeMemberSubject = new BehaviorSubject<ActiveMember | null>({
      id: 1, groupId: 7, displayName: 'Alice', timeZone: memberZone
    });

    TestBed.configureTestingModule({
      declarations: [CalendarComponent],
      imports: [CommonModule, RouterTestingModule],
      providers: [
        {provide: EventsService, useValue: eventsService},
        {provide: AvailabilityService, useValue: availabilityService},
        {
          provide: AuthService,
          useValue: {claims: () => claims} as unknown as AuthService
        },
        {
          provide: MemberSessionService,
          useValue: {
            activeMember$: activeMemberSubject.asObservable(),
            currentMember: () => activeMemberSubject.value
          } as unknown as MemberSessionService
        }
      ]
    });

    fixture = TestBed.createComponent(CalendarComponent);
    fixture.detectChanges();
  }

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  function allByTestId(testId: string): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll(`[data-testid="${testId}"]`)) as HTMLElement[];
  }

  function gridCells(): HTMLElement[] {
    return Array.from(
      fixture.nativeElement.querySelectorAll('[data-testid^="calendar-day-"]')
    ) as HTMLElement[];
  }

  function cell(date: string): HTMLElement {
    const element = fixture.nativeElement.querySelector(
      `[data-testid="calendar-day-${date}"]`);
    if (!element) {
      throw new Error(`No calendar cell for ${date}`);
    }
    return element as HTMLElement;
  }

  function chipsIn(date: string): HTMLElement[] {
    return Array.from(cell(date).querySelectorAll(
      '[data-testid="calendar-event-chip"]')) as HTMLElement[];
  }

  function clickTestId(testId: string): void {
    const element = byTestId(testId) as HTMLButtonElement | null;
    if (!element) {
      throw new Error(`No element with data-testid ${testId}`);
    }
    element.click();
    fixture.detectChanges();
  }

  function clickCell(date: string): void {
    cell(date).click();
    fixture.detectChanges();
  }

  function detailGroup(status: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(
      `[data-testid="calendar-detail-group"][data-status="${status}"]`) as HTMLElement | null;
  }

  function lastSummaryRequest(): {
    groupName: string; from: string; to: string; viewerZone: string
  } {
    const args = availabilityService.summary.calls.mostRecent().args;
    return {
      groupName: args[0],
      from: dateValue(args[1]),
      to: dateValue(args[2]),
      viewerZone: args[3] ?? ''
    };
  }

  it('shows the loading state and then the grid', () => {
    const summarySubject = new Subject<AvailabilitySummary>();
    configure(of([]), summarySubject.asObservable());

    expect(byTestId('calendar-loading')).not.toBeNull();
    expect(byTestId('calendar-grid')).toBeNull();

    summarySubject.next(buildSummary('2026-03-01', '2026-04-04'));
    summarySubject.complete();
    fixture.detectChanges();

    expect(byTestId('calendar-loading')).toBeNull();
    expect(byTestId('calendar-grid')).not.toBeNull();
    expect(gridCells().length).toBe(35);
  });

  it('shows a confirmed event and availability together in the same cell (AC1)', () => {
    const confirmed = makeEvent({
      id: 20,
      title: 'Team dinner',
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 1, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 1
    });
    configure(of([confirmed]), (from, to) => of(buildSummary(from, to, [
      {memberId: 1, displayName: 'Alice', defaultStatus: 'FREE'},
      {
        memberId: 2,
        displayName: 'Bob',
        days: {'2026-03-12': {status: 'PARTIAL'}},
        defaultStatus: 'NONE'
      }
    ])));

    const target = cell('2026-03-12');
    const chips = chipsIn('2026-03-12');
    expect(chips.length).toBe(1);
    expect(chips[0].textContent).toContain('Team dinner');

    const availability = target.querySelector(
      '[data-testid="calendar-availability"]') as HTMLElement | null;
    expect(availability).not.toBeNull();
    expect(availability?.textContent).toContain('1 free');
    expect(availability?.textContent).toContain('1 partly');
    expect(target.getAttribute('aria-label')).toBe('Mar 12, 1 event, 1 of 2 free');
  });

  it('shows a proposed event as a tentative chip on each candidate date (AC1)', () => {
    const proposed = makeEvent({
      id: 21,
      title: 'Maybe brunch',
      status: 'PROPOSED',
      allDay: true,
      dates: [
        {id: 2, date: '2026-03-13', addedByName: 'Alice', votes: []},
        {id: 3, date: '2026-03-14', addedByName: 'Alice', votes: []}
      ]
    });
    configure(of([proposed]));

    for (const date of ['2026-03-13', '2026-03-14']) {
      const chips = chipsIn(date);
      expect(chips.length).toBe(1);
      expect(chips[0].textContent).toContain('Maybe brunch');
      expect(chips[0].getAttribute('data-tentative')).toBe('true');
      expect(chips[0].className).toContain('border-dashed');
    }
  });

  it('does not render cancelled or archived events', () => {
    const cancelled = makeEvent({
      id: 22,
      title: 'Cancelled thing',
      status: 'CANCELLED',
      dates: [{id: 1, date: '2026-03-12', addedByName: 'Alice', votes: []}]
    });
    const archived = makeEvent({
      id: 23,
      title: 'Archived thing',
      status: 'CONFIRMED',
      archived: true,
      dates: [{id: 2, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 2
    });
    const active = makeEvent({
      id: 24,
      title: 'Visible thing',
      status: 'CONFIRMED',
      dates: [{id: 3, date: '2026-03-13', addedByName: 'Alice', votes: []}],
      confirmedDateId: 3
    });
    configure(of([cancelled, archived, active]));

    expect(chipsIn('2026-03-12').length).toBe(0);
    expect(chipsIn('2026-03-13').length).toBe(1);
    expect(chipsIn('2026-03-13')[0].textContent).toContain('Visible thing');
    expect(fixture.nativeElement.textContent).not.toContain('Cancelled thing');
    expect(fixture.nativeElement.textContent).not.toContain('Archived thing');
  });

  it('shows at most two event chips per day and a more indicator', () => {
    const events = [1, 2, 3].map(number => makeEvent({
      id: 30 + number,
      title: `Event ${number}`,
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 10 + number, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 10 + number
    }));
    configure(of(events));

    expect(chipsIn('2026-03-12').length).toBe(2);
    const more = cell('2026-03-12').querySelector('[data-testid="calendar-more"]');
    expect(more?.textContent).toContain('+1 more');
    expect(cell('2026-03-12').getAttribute('aria-label')).toContain('3 events');
  });

  it('shows event times in the viewer zone in 12-hour format and shifts crossed dates', () => {
    const timed = makeEvent({
      id: 40,
      title: 'Late show',
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      dates: [{id: 4, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 4
    });
    configure(of([timed]), (from, to) => of(buildSummary(from, to)), undefined, 'Asia/Tokyo');

    expect(lastSummaryRequest().viewerZone).toBe('Asia/Tokyo');
    expect(byTestId('calendar-zone-note')?.textContent).toContain('Times shown in Asia/Tokyo.');
    expect(chipsIn('2026-03-12').length).toBe(0);
    const chips = chipsIn('2026-03-13');
    expect(chips.length).toBe(1);
    expect(chips[0].textContent).toContain('Late show');
    expect(chips[0].textContent).toContain('8:30 AM');
  });

  it('navigates to the next and previous month and re-requests the new range', () => {
    configure();

    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('March 2026');
    expect(lastSummaryRequest()).toEqual({
      groupName: 'MyGroup', from: '2026-03-01', to: '2026-04-04', viewerZone: 'UTC'
    });

    clickTestId('calendar-next');

    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('April 2026');
    expect(lastSummaryRequest()).toEqual({
      groupName: 'MyGroup', from: '2026-03-29', to: '2026-05-02', viewerZone: 'UTC'
    });
    expect(cell('2026-04-01').getAttribute('aria-label')).toBe('Apr 1, no events, 1 of 2 free');

    clickTestId('calendar-previous');

    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('March 2026');
    expect(lastSummaryRequest()).toEqual({
      groupName: 'MyGroup', from: '2026-03-01', to: '2026-04-04', viewerZone: 'UTC'
    });
    expect(availabilityService.summary).toHaveBeenCalledTimes(3);
    expect(eventsService.list).toHaveBeenCalledTimes(3);
  });

  it('returns to the current month with Today', () => {
    configure();

    clickTestId('calendar-next');
    clickTestId('calendar-next');
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('May 2026');

    clickTestId('calendar-today');

    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('March 2026');
    expect(lastSummaryRequest().from).toBe('2026-03-01');
  });

  it('settles rapid next clicks on the last month and ignores stale responses', () => {
    const pending: Array<{from: string; to: string; subject: Subject<AvailabilitySummary>}> = [];
    const summarySource = (
      from: Date | string,
      to: Date | string
    ): Observable<AvailabilitySummary> => {
      const subject = new Subject<AvailabilitySummary>();
      pending.push({from: dateValue(from), to: dateValue(to), subject});
      return subject.asObservable();
    };
    configure(of([]), summarySource);

    expect(pending.length).toBe(1);
    clickTestId('calendar-next');
    clickTestId('calendar-next');
    clickTestId('calendar-next');

    expect(pending.length).toBe(4);
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('June 2026');
    expect(pending[3].from).toBe('2026-05-31');
    expect(pending[3].to).toBe('2026-07-04');

    pending[0].subject.next(buildSummary(pending[0].from, pending[0].to));
    pending[0].subject.complete();
    fixture.detectChanges();
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('June 2026');
    expect(byTestId('calendar-loading')).not.toBeNull();

    pending[1].subject.next(buildSummary(pending[1].from, pending[1].to));
    pending[1].subject.complete();
    pending[2].subject.next(buildSummary(pending[2].from, pending[2].to));
    pending[2].subject.complete();
    fixture.detectChanges();
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('June 2026');
    expect(byTestId('calendar-loading')).not.toBeNull();

    pending[3].subject.next(buildSummary(pending[3].from, pending[3].to));
    pending[3].subject.complete();
    fixture.detectChanges();

    expect(byTestId('calendar-loading')).toBeNull();
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('June 2026');
    expect(cell('2026-06-10').getAttribute('aria-label')).toBe('Jun 10, no events, 1 of 2 free');
    expect(fixture.nativeElement.querySelector('[data-testid="calendar-day-2026-03-12"]')).toBeNull();
  });

  it('shows the error state and retries the load', () => {
    configure(of([]), () => throwError(() => new Error('boom')));

    expect(byTestId('calendar-error')).not.toBeNull();
    expect(byTestId('calendar-grid')).toBeNull();

    availabilityService.summary.and.callFake(
      (_groupName: string, from: Date | string, to: Date | string) =>
        of(buildSummary(from, to))
    );
    clickTestId('calendar-retry');

    expect(availabilityService.summary).toHaveBeenCalledTimes(2);
    expect(byTestId('calendar-error')).toBeNull();
    expect(byTestId('calendar-grid')).not.toBeNull();
  });

  it('renders the grid without errors for an empty group', () => {
    configure(of([]), (from, to) => of(buildSummary(from, to, [])));

    expect(byTestId('calendar-error')).toBeNull();
    expect(byTestId('calendar-loading')).toBeNull();
    expect(byTestId('calendar-empty')).not.toBeNull();
    expect(byTestId('calendar-grid')).not.toBeNull();
    expect(gridCells().length).toBe(35);
    expect(cell('2026-03-12').getAttribute('aria-label'))
      .toBe('Mar 12, no events, no availability info');
    expect(allByTestId('calendar-event-chip').length).toBe(0);
    expect(allByTestId('calendar-availability').length).toBe(0);
  });

  it('shows the error state without a group and does not call the services', () => {
    configure(of([]), (from, to) => of(buildSummary(from, to)), null);

    expect(byTestId('calendar-error')).not.toBeNull();
    expect(eventsService.list).not.toHaveBeenCalled();
    expect(availabilityService.summary).not.toHaveBeenCalled();
  });

  it('renders a back link to the events page', () => {
    configure();

    const link = byTestId('calendar-back-link') as HTMLAnchorElement | null;
    expect(link).not.toBeNull();
    expect(link?.tagName).toBe('A');
    expect(link?.getAttribute('href')).toBe('/page/7/events');
    expect(link?.textContent).toContain('Back to Events');
  });

  it('marks today and mutes past days', () => {
    configure();

    const today = cell('2026-03-10');
    expect(today.className).toContain('calendar-cell-today');
    expect(today.getAttribute('aria-label')).toContain('today');
    expect(cell('2026-03-11').getAttribute('aria-label')).not.toContain('today');

    expect(cell('2026-03-09').className).toContain('opacity-70');
    expect(cell('2026-03-11').className).not.toContain('opacity-70');
  });

  it('renders event dots of each kind and the availability marker in the same cell (AC1)', () => {
    const confirmed = makeEvent({
      id: 70,
      title: 'Confirmed thing',
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 1, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 1
    });
    const proposed = makeEvent({
      id: 71,
      title: 'Proposed thing',
      status: 'PROPOSED',
      allDay: true,
      dates: [{id: 2, date: '2026-03-12', addedByName: 'Alice', votes: []}]
    });
    configure(of([confirmed, proposed]), (from, to) => of(buildSummary(from, to, [
      {memberId: 1, displayName: 'Alice', defaultStatus: 'FREE'},
      {memberId: 2, displayName: 'Bob', defaultStatus: 'NONE'},
      {memberId: 3, displayName: 'Cara', defaultStatus: 'NONE'}
    ])));

    const target = cell('2026-03-12');
    expect(target.querySelectorAll('[data-testid="calendar-dot-confirmed"]').length).toBe(1);
    expect(target.querySelectorAll('[data-testid="calendar-dot-tentative"]').length).toBe(1);
    const bar = target.querySelector('[data-testid="calendar-availability-bar"]') as HTMLElement | null;
    expect(bar).not.toBeNull();
    expect(bar?.getAttribute('data-level')).toBe('low');
    expect(target.getAttribute('aria-label')).toBe('Mar 12, 2 events, 1 of 3 free');
  });

  it('renders tentative and confirmed dots with distinct DOM markers', () => {
    const confirmed = makeEvent({
      id: 72,
      title: 'Confirmed thing',
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 1, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 1
    });
    const proposed = makeEvent({
      id: 73,
      title: 'Proposed thing',
      status: 'PROPOSED',
      allDay: true,
      dates: [{id: 2, date: '2026-03-12', addedByName: 'Alice', votes: []}]
    });
    configure(of([confirmed, proposed]));

    const confirmedDot = cell('2026-03-12').querySelector(
      '[data-testid="calendar-dot-confirmed"]') as HTMLElement | null;
    const tentativeDot = cell('2026-03-12').querySelector(
      '[data-testid="calendar-dot-tentative"]') as HTMLElement | null;
    expect(confirmedDot).not.toBeNull();
    expect(tentativeDot).not.toBeNull();
    expect(confirmedDot?.getAttribute('data-dot-kind')).toBe('confirmed');
    expect(confirmedDot?.className).toContain('bg-primary');
    expect(tentativeDot?.getAttribute('data-dot-kind')).toBe('tentative');
    expect(tentativeDot?.className).toContain('border-2');
    expect(tentativeDot?.className).not.toBe(confirmedDot?.className);
  });

  it('shows two event dots and a plus overflow marker when a day has more than three events', () => {
    const events = [1, 2, 3, 4].map(number => makeEvent({
      id: 80 + number,
      title: `Event ${number}`,
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 20 + number, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 20 + number
    }));
    configure(of(events));

    const dots = cell('2026-03-12').querySelectorAll(
      '[data-testid="calendar-dots"] [data-testid^="calendar-dot-"]');
    expect(dots.length).toBe(3);
    expect((dots[0] as HTMLElement).getAttribute('data-testid')).toBe('calendar-dot-confirmed');
    expect((dots[1] as HTMLElement).getAttribute('data-testid')).toBe('calendar-dot-confirmed');
    expect((dots[2] as HTMLElement).getAttribute('data-testid')).toBe('calendar-dot-more');
    expect((dots[2] as HTMLElement).textContent).toContain('+');
  });

  it('renders no dots and a neutral marker for a day with no data', () => {
    configure(of([]), (from, to) => of(buildSummary(from, to, [])));

    const target = cell('2026-03-12');
    expect(target.querySelectorAll('[data-testid^="calendar-dot-"]').length).toBe(0);
    const bar = target.querySelector('[data-testid="calendar-availability-bar"]') as HTMLElement | null;
    expect(bar).not.toBeNull();
    expect(bar?.getAttribute('data-level')).toBe('none');
    expect(bar?.className).toContain('bg-gray-300');
    expect(target.getAttribute('aria-label')).toBe('Mar 12, no events, no availability info');
  });

  it('scales the availability marker colour by free ratio', () => {
    configure(of([]), (from, to) => of(buildSummary(from, to, [
      {
        memberId: 1,
        displayName: 'Alice',
        days: {
          '2026-03-12': {status: 'FREE'},
          '2026-03-13': {status: 'FREE'},
          '2026-03-15': {status: 'FREE'}
        },
        defaultStatus: 'NONE'
      },
      {memberId: 2, displayName: 'Bob', days: {'2026-03-12': {status: 'FREE'}, '2026-03-15': {status: 'FREE'}}, defaultStatus: 'NONE'},
      {memberId: 3, displayName: 'Cara', days: {'2026-03-12': {status: 'FREE'}}, defaultStatus: 'NONE'},
      {memberId: 4, displayName: 'Dan', defaultStatus: 'NONE'}
    ])));

    const high = cell('2026-03-12').querySelector(
      '[data-testid="calendar-availability-bar"]') as HTMLElement;
    const low = cell('2026-03-13').querySelector(
      '[data-testid="calendar-availability-bar"]') as HTMLElement;
    const none = cell('2026-03-14').querySelector(
      '[data-testid="calendar-availability-bar"]') as HTMLElement;
    const medium = cell('2026-03-15').querySelector(
      '[data-testid="calendar-availability-bar"]') as HTMLElement;
    expect(high.getAttribute('data-level')).toBe('high');
    expect(high.className).toContain('bg-secondary-500');
    expect(low.getAttribute('data-level')).toBe('low');
    expect(low.className).toContain('bg-amber-400');
    expect(none.getAttribute('data-level')).toBe('none');
    expect(none.className).toContain('bg-gray-300');
    expect(medium.getAttribute('data-level')).toBe('medium');
    expect(medium.className).toContain('bg-secondary-300');
  });

  it('renders the mobile legend below the grid', () => {
    configure();

    const legend = byTestId('calendar-legend');
    expect(legend).not.toBeNull();
    expect(legend?.textContent).toContain('Confirmed');
    expect(legend?.textContent).toContain('Tentative');
    expect(legend?.textContent).toContain('Availability');
    expect(byTestId('calendar-legend-confirmed')).not.toBeNull();
    expect(byTestId('calendar-legend-tentative')).not.toBeNull();
  });

  it('opens a detail panel with the day events and availability together (AC1)', () => {
    const confirmed = makeEvent({
      id: 50,
      title: 'Team dinner',
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 1, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 1
    });
    const proposed = makeEvent({
      id: 51,
      title: 'Maybe brunch',
      status: 'PROPOSED',
      allDay: true,
      dates: [{id: 2, date: '2026-03-12', addedByName: 'Alice', votes: []}]
    });
    configure(of([confirmed, proposed]), (from, to) => of(buildSummary(from, to, [
      {memberId: 1, displayName: 'Alice', days: {'2026-03-12': {status: 'FREE'}}, defaultStatus: 'NONE'},
      {
        memberId: 2,
        displayName: 'Bob',
        days: {
          '2026-03-12': {
            status: 'PARTIAL',
            windows: [{startTime: '09:00:00', endTime: '12:00:00', status: 'BUSY'}]
          }
        },
        defaultStatus: 'NONE'
      }
    ])));

    clickCell('2026-03-12');

    const detail = byTestId('calendar-detail');
    expect(detail).not.toBeNull();
    expect(detail?.textContent).toContain('Team dinner');
    expect(detail?.textContent).toContain('Maybe brunch');
    expect(detail?.textContent).toContain('Alice');
    expect(detail?.textContent).toContain('Bob');
    expect(byTestId('calendar-detail-tentative')?.textContent).toContain('Tentative');
    expect(detailGroup('FREE')?.textContent).toContain('Alice');
    expect(detailGroup('PARTIAL')?.textContent).toContain('Bob');
  });

  it('lists members under their status group with windows in 12-hour format', () => {
    configure(of([]), (from, to) => of(buildSummary(from, to, [
      {
        memberId: 1,
        displayName: 'Alice',
        days: {
          '2026-03-12': {
            status: 'PARTIAL',
            windows: [{startTime: '09:00:00', endTime: '12:00:00', status: 'BUSY'}]
          }
        },
        defaultStatus: 'NONE'
      },
      {memberId: 2, displayName: 'Bob', days: {'2026-03-12': {status: 'FREE'}}, defaultStatus: 'NONE'},
      {memberId: 3, displayName: 'Cara', days: {'2026-03-12': {status: 'BUSY'}}, defaultStatus: 'NONE'},
      {memberId: 4, displayName: 'Dan', days: {'2026-03-12': {status: 'NONE'}}, defaultStatus: 'NONE'}
    ])));

    clickCell('2026-03-12');

    expect(detailGroup('FREE')?.textContent).toContain('Bob');
    expect(detailGroup('PARTIAL')?.textContent).toContain('Alice');
    expect(detailGroup('PARTIAL')?.textContent).toContain('Partial');
    expect(detailGroup('BUSY')?.textContent).toContain('Cara');
    expect(detailGroup('NONE')?.textContent).toContain('Dan');
    const windows = detailGroup('PARTIAL')?.querySelectorAll(
      '[data-testid="calendar-detail-window"]');
    expect(windows?.length).toBe(1);
    expect(windows?.[0].textContent).toContain('Busy 9:00 AM–12:00 PM');
  });

  it('shows an empty message when the selected day has nothing', () => {
    configure(of([]), (from, to) => of(buildSummary(from, to, [])));

    clickCell('2026-03-12');

    expect(byTestId('calendar-detail')).not.toBeNull();
    expect(byTestId('calendar-detail-empty')?.textContent).toContain('Nothing scheduled');
    expect(byTestId('calendar-detail-events')).toBeNull();
    expect(byTestId('calendar-detail-availability')).toBeNull();
  });

  it('shows the no-events message when only availability exists', () => {
    configure();

    clickCell('2026-03-12');

    expect(byTestId('calendar-detail-no-events')?.textContent).toContain('No events');
    expect(byTestId('calendar-detail-availability')).not.toBeNull();
  });

  it('links each event in the detail panel to the event route', () => {
    const confirmed = makeEvent({
      id: 60,
      title: 'Team dinner',
      status: 'CONFIRMED',
      allDay: true,
      dates: [{id: 1, date: '2026-03-12', addedByName: 'Alice', votes: []}],
      confirmedDateId: 1
    });
    configure(of([confirmed]));

    clickCell('2026-03-12');

    const link = byTestId('calendar-detail-event') as HTMLAnchorElement | null;
    expect(link).not.toBeNull();
    expect(link?.tagName).toBe('A');
    expect(link?.getAttribute('href')).toBe('/page/7/events/60');
    expect(link?.textContent).toContain('Team dinner');
    expect(link?.textContent).toContain('All day');
  });

  it('toggles the detail panel, opens on keyboard activation, and closes on Escape or the close button', () => {
    configure();

    cell('2026-03-12').dispatchEvent(new MouseEvent('click', {bubbles: true, detail: 0}));
    fixture.detectChanges();
    expect(byTestId('calendar-detail')).not.toBeNull();
    expect(cell('2026-03-12').getAttribute('aria-pressed')).toBe('true');

    clickCell('2026-03-12');
    expect(byTestId('calendar-detail')).toBeNull();
    expect(cell('2026-03-12').getAttribute('aria-pressed')).toBe('false');

    clickCell('2026-03-12');
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape'}));
    fixture.detectChanges();
    expect(byTestId('calendar-detail')).toBeNull();

    clickCell('2026-03-12');
    const closeButton = byTestId('calendar-detail-close') as HTMLButtonElement | null;
    expect(closeButton?.tagName).toBe('BUTTON');
    closeButton?.click();
    fixture.detectChanges();
    expect(byTestId('calendar-detail')).toBeNull();
  });

  it('clears a selection when the month changes and the day is no longer visible', () => {
    configure();

    clickCell('2026-03-12');
    expect(byTestId('calendar-detail')).not.toBeNull();

    clickTestId('calendar-next');
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('April 2026');
    expect(byTestId('calendar-detail')).toBeNull();

    clickTestId('calendar-previous');
    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('March 2026');
    expect(byTestId('calendar-detail')).toBeNull();
  });

  it('keeps a selection when the day remains visible in the new month grid', () => {
    configure();

    clickCell('2026-04-02');
    expect(cell('2026-04-02').getAttribute('aria-pressed')).toBe('true');
    expect(byTestId('calendar-detail')).not.toBeNull();

    clickTestId('calendar-next');

    expect(byTestId('calendar-month')?.textContent?.trim()).toBe('April 2026');
    expect(byTestId('calendar-detail')).not.toBeNull();
    expect(byTestId('calendar-detail-title')?.textContent).toContain('2 Apr 2026');
    expect(cell('2026-04-02').getAttribute('aria-pressed')).toBe('true');
  });
});
