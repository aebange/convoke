import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {RouterTestingModule} from '@angular/router/testing';
import {Observable, of, Subject, throwError} from 'rxjs';
import {EventsComponent} from './events.component';
import {EventsService} from '../../services/events.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {ActiveMember} from '../../models/groups/group.models';
import {EventSummary} from '../../models/events/event.models';
import {formatVotingCutoff} from '../../utilities/event-time';

describe('EventsComponent', () => {
  let fixture: ComponentFixture<EventsComponent>;
  let eventsService: jasmine.SpyObj<EventsService>;

  const event = (overrides: Partial<EventSummary> = {}): EventSummary => ({
    id: 1,
    title: 'Games night',
    description: 'Bring snacks',
    status: 'PROPOSED',
    location: null,
    allDay: true,
    startTime: null,
    endTime: null,
    timeZone: 'UTC',
    createdById: 5,
    createdByName: 'Alice',
    createdAt: '2026-12-13T18:30:00',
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
  });

  const viewer = (timeZone: string): ActiveMember =>
    ({id: 5, groupId: 7, displayName: 'Alice', timeZone});

  function configure(
    events: Observable<EventSummary[]>,
    claims: {groupName?: string; groupId?: number} | null = {groupName: 'MyGroup', groupId: 7},
    activeMember: ActiveMember | null = viewer('UTC'),
  ): void {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['list']);
    eventsService.list.and.returnValue(events);

    TestBed.configureTestingModule({
      declarations: [EventsComponent],
      imports: [CommonModule, RouterTestingModule],
      providers: [
        {provide: EventsService, useValue: eventsService},
        {
          provide: AuthService,
          useValue: {claims: () => claims} as unknown as AuthService
        },
        {
          provide: MemberSessionService,
          useValue: {activeMember$: of(activeMember)}
        }
      ]
    });

    fixture = TestBed.createComponent(EventsComponent);
    fixture.detectChanges();
  }

  function renderedCards(): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll('[data-testid="event-card"]'));
  }

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  function allByTestId(testId: string): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll(`[data-testid="${testId}"]`));
  }

  it('shows the loading state first and then the board', () => {
    const subject = new Subject<EventSummary[]>();
    configure(subject.asObservable());

    expect(byTestId('events-loading')).not.toBeNull();

    subject.next([event()]);
    subject.complete();
    fixture.detectChanges();

    expect(byTestId('events-loading')).toBeNull();
    expect(renderedCards().length).toBe(1);
  });

  it('renders every event with title, creator name, status badge and newest first', () => {
    const newest = event({id: 3, title: 'Newest', createdByName: 'Cara', status: 'CONFIRMED'});
    const middle = event({id: 2, title: 'Middle', createdByName: 'Bob', status: 'PROPOSED'});
    const oldest = event({id: 1, title: 'Oldest', createdByName: 'Alice', status: 'PROPOSED'});

    configure(of([newest, middle, oldest]));

    const cards = renderedCards();
    expect(cards.length).toBe(3);
    expect(cards[0].textContent).toContain('Newest');
    expect(cards[0].textContent).toContain('Cara');
    expect(cards[1].textContent).toContain('Middle');
    expect(cards[2].textContent).toContain('Oldest');

    const badges = allByTestId('event-status');
    expect(badges.length).toBe(3);
    expect(badges[0].textContent).toContain('Confirmed');
    expect(badges[1].textContent).toContain('Proposed');
    expect(badges[2].textContent).toContain('Proposed');
  });

  it('shows the location and no time text for an undated event', () => {
    configure(of([
      event({id: 1, title: 'Undated', location: 'The Blue Door', allDay: true, dates: []})
    ]));

    const locations = allByTestId('event-location');
    expect(locations.length).toBe(1);
    expect(locations[0].textContent).toContain('The Blue Door');
    expect(byTestId('event-schedule')).toBeNull();
    expect(renderedCards()[0].textContent).not.toContain('All day');
  });

  it('shows the date and time label for a scheduled event', () => {
    const timed = event({
      id: 2,
      title: 'Timed',
      status: 'CONFIRMED',
      location: 'The Blue Door',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      confirmedDateId: 11,
      dates: [{id: 11, date: '2026-12-20', addedByName: 'Alice', votes: []}]
    });
    const allDay = event({
      id: 1,
      title: 'All day',
      status: 'CONFIRMED',
      location: null,
      allDay: true,
      confirmedDateId: 12,
      dates: [{id: 12, date: '2026-12-21', addedByName: 'Alice', votes: []}]
    });

    configure(of([timed, allDay]));

    const schedules = allByTestId('event-schedule');
    expect(schedules.length).toBe(2);
    expect(schedules[0].textContent).toContain('20');
    expect(schedules[0].textContent).toContain('2026');
    expect(schedules[0].textContent).toContain('7:30 PM – 10:00 PM');
    expect(schedules[1].textContent).toContain('21');
    expect(schedules[1].textContent).toContain('All day');
  });

  it('shows the number of proposed dates and the time label for a voting event', () => {
    configure(of([
      event({
        id: 2,
        title: 'Voting event',
        status: 'PROPOSED',
        allDay: false,
        startTime: '19:30:00',
        endTime: '22:00:00',
        votingConfig: {
          votingCutoff: '2026-12-20T18:00:00Z',
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        },
        dates: [
          {id: 11, date: '2026-12-20', addedByName: 'Alice', votes: []},
          {id: 12, date: '2026-12-21', addedByName: 'Alice', votes: []},
          {id: 13, date: '2026-12-22', addedByName: 'Alice', votes: []}
        ]
      })
    ]));

    const schedule = byTestId('event-schedule');
    expect(schedule?.textContent).toContain('3 dates proposed');
    expect(schedule?.textContent).toContain('7:30 PM – 10:00 PM');
  });

  it('shows the voting cutoff only on events with voting', () => {
    const cutoff = new Date(Date.now() + 4 * 24 * 60 * 60 * 1000).toISOString();
    configure(of([
      event({
        id: 2,
        title: 'Voting event',
        votingConfig: {
          votingCutoff: cutoff,
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        }
      }),
      event({id: 1, title: 'Plain event', votingConfig: null})
    ]));

    const cutoffs = allByTestId('event-voting-cutoff');
    expect(cutoffs.length).toBe(1);
    expect(cutoffs[0].textContent).toContain('Voting closes in');
    expect(cutoffs[0].textContent).toContain(formatVotingCutoff(cutoff));
    expect(cutoffs[0].textContent).toContain('4 days');
  });

  it('shows voting closed on an event preview once the cutoff is in the past', () => {
    const cutoff = new Date(Date.now() - 10 * 60 * 1000).toISOString();
    configure(of([
      event({
        id: 2,
        title: 'Voting event',
        votingConfig: {
          votingCutoff: cutoff,
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        }
      })
    ]));

    const cutoffLabel = byTestId('event-voting-cutoff')?.textContent ?? '';
    expect(cutoffLabel).toContain('Voting closed');
    expect(cutoffLabel).toContain('10 minutes ago');
  });

  it('shows voting closed on a confirmed event even if the cutoff is in the future', () => {
    const cutoff = new Date(Date.now() + 4 * 24 * 60 * 60 * 1000).toISOString();
    const confirmedAt = new Date(Date.now() - 10 * 60 * 1000).toISOString();
    configure(of([
      event({
        id: 2,
        title: 'Confirmed voting event',
        status: 'CONFIRMED',
        confirmedAt,
        votingConfig: {
          votingCutoff: cutoff,
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'MANUAL',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        }
      })
    ]));

    const cutoffLabel = byTestId('event-voting-cutoff')?.textContent ?? '';
    expect(cutoffLabel).toContain('Voting closed');
    expect(cutoffLabel).toContain('10 minutes ago');
  });

  it('shows the empty state when the group has no events', () => {
    configure(of([]));

    expect(byTestId('events-empty')).not.toBeNull();
    expect(renderedCards().length).toBe(0);
  });

  it('shows the error state when loading fails and reloads on retry', () => {
    configure(throwError(() => new Error('boom')));
    expect(byTestId('events-error')).not.toBeNull();

    eventsService.list.and.returnValue(of([event()]));
    ((byTestId('events-error') as HTMLElement).querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(eventsService.list).toHaveBeenCalledTimes(2);
    expect(byTestId('events-error')).toBeNull();
    expect(renderedCards().length).toBe(1);
  });

  it('shows the error state when the token has no group', () => {
    configure(of([]), null);

    expect(byTestId('events-error')).not.toBeNull();
    expect(eventsService.list).not.toHaveBeenCalled();
  });

  it('links every card to the event details route and offers the create route', () => {
    configure(of([event({id: 42}), event({id: 43})]));

    const cards = renderedCards();
    expect(cards[0].getAttribute('href')).toBe('/page/7/events/42');
    expect(cards[1].getAttribute('href')).toBe('/page/7/events/43');
    expect(byTestId('create-event-link')?.getAttribute('href')).toBe('/page/7/events/new');
  });

  it('renders a Calendar link to the group calendar route (AC1 reachability)', () => {
    configure(of([event()]));

    const link = byTestId('events-calendar-link') as HTMLAnchorElement | null;
    expect(link).not.toBeNull();
    expect(link?.tagName).toBe('A');
    expect(link?.getAttribute('href')).toBe('/page/7/calendar');
    expect(link?.textContent).toContain('Calendar');
    expect(byTestId('create-event-link')).not.toBeNull();
  });

  it('hides the Calendar link while the group id is unknown', () => {
    configure(of([]), {groupName: 'MyGroup'});

    expect(byTestId('events-error')).not.toBeNull();
    expect(byTestId('events-calendar-link')).toBeNull();
  });

  it('keeps the Calendar link available in loading and empty states', () => {
    const subject = new Subject<EventSummary[]>();
    configure(subject.asObservable());

    expect(byTestId('events-loading')).not.toBeNull();
    expect(byTestId('events-calendar-link')?.getAttribute('href')).toBe('/page/7/calendar');

    subject.next([]);
    subject.complete();
    fixture.detectChanges();

    expect(byTestId('events-empty')).not.toBeNull();
    expect(byTestId('events-calendar-link')?.getAttribute('href')).toBe('/page/7/calendar');
  });

  it('keeps the Calendar link available in the error state', () => {
    configure(throwError(() => new Error('boom')));

    expect(byTestId('events-error')).not.toBeNull();
    expect(byTestId('events-calendar-link')?.getAttribute('href')).toBe('/page/7/calendar');
  });

  it('renders a cancelled event with a muted cancelled pill and no schedule text', () => {
    configure(of([
      event({
        id: 5,
        title: 'Cancelled night',
        status: 'CANCELLED',
        cancelledAt: '2026-12-14T10:15:00Z',
        cancelledBy: 'Bob',
        archived: false,
        votingConfig: {
          votingCutoff: '2026-12-20T18:00:00Z',
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        },
        dates: [
          {id: 11, date: '2026-12-20', addedByName: 'Alice', votes: []},
          {id: 12, date: '2026-12-21', addedByName: 'Alice', votes: []}
        ]
      })
    ]));

    const badge = byTestId('event-status');
    expect(badge?.textContent).toContain('Cancelled');
    expect(badge?.className).toContain('text-gray-600');
    expect(byTestId('event-schedule')).toBeNull();
    expect(byTestId('event-voting-cutoff')).toBeNull();
  });

  it('hides archived events by default and shows them after the toggle', () => {
    const active = event({id: 3, title: 'Active'});
    const cancelled = event({
      id: 2,
      title: 'Recently cancelled',
      status: 'CANCELLED',
      cancelledAt: '2026-12-14T10:15:00Z',
      cancelledBy: 'Bob',
      archived: false
    });
    const archived = event({
      id: 1,
      title: 'Old cancelled',
      status: 'CANCELLED',
      cancelledAt: '2026-11-14T10:15:00Z',
      cancelledBy: 'Bob',
      archived: true
    });
    configure(of([active, cancelled, archived]));

    const cards = renderedCards();
    expect(cards.length).toBe(2);
    expect(cards[0].textContent).toContain('Active');
    expect(cards[1].textContent).toContain('Recently cancelled');
    expect(cards[1].textContent).toContain('Cancelled');
    const toggle = byTestId('events-archived-toggle');
    expect(toggle?.textContent).toContain('Show 1 archived');
    expect(toggle?.getAttribute('aria-pressed')).toBe('false');

    toggle!.click();
    fixture.detectChanges();

    expect(renderedCards().length).toBe(3);
    expect(renderedCards()[2].textContent).toContain('Old cancelled');
    expect(byTestId('events-archived-toggle')?.textContent).toContain('Hide archived');
    expect(eventsService.list).toHaveBeenCalledTimes(1);
  });

  it('hides the archived toggle when no events are archived', () => {
    configure(of([event({id: 1, archived: false})]));

    expect(byTestId('events-archived-toggle')).toBeNull();
  });

  it('shows the same timed event in a Europe/London viewer zone with date rollover', () => {
    const timed = event({
      id: 2,
      title: 'Timed',
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      confirmedDateId: 11,
      dates: [{id: 11, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    });
    const allDay = event({
      id: 1,
      title: 'All day',
      status: 'CONFIRMED',
      allDay: true,
      timeZone: null,
      confirmedDateId: 12,
      dates: [{id: 12, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    });

    configure(of([timed, allDay]), undefined, viewer('Europe/London'));

    const schedules = allByTestId('event-schedule');
    expect(schedules[0].textContent).toContain('Fri 16 Jan 2026');
    expect(schedules[0].textContent).toContain('12:30 AM – 3:00 AM');
    expect(schedules[1].textContent).toContain('Thu 15 Jan 2026');
    expect(schedules[1].textContent).toContain('All day');
  });

  it('shows the same timed event in an America/New_York viewer zone without shifting the date', () => {
    const timed = event({
      id: 2,
      title: 'Timed',
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      confirmedDateId: 11,
      dates: [{id: 11, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    });
    const allDay = event({
      id: 1,
      title: 'All day',
      status: 'CONFIRMED',
      allDay: true,
      timeZone: null,
      confirmedDateId: 12,
      dates: [{id: 12, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    });

    configure(of([timed, allDay]), undefined, viewer('America/New_York'));

    const schedules = allByTestId('event-schedule');
    expect(schedules[0].textContent).toContain('Thu 15 Jan 2026');
    expect(schedules[0].textContent).toContain('7:30 PM – 10:00 PM');
    expect(schedules[1].textContent).toContain('Thu 15 Jan 2026');
    expect(schedules[1].textContent).toContain('All day');
  });

  it('shows the voting cutoff absolute in a Europe/London viewer zone', () => {
    configure(of([
      event({
        id: 2,
        title: 'Voting event',
        votingConfig: {
          votingCutoff: '2026-12-20T18:00:00Z',
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        }
      })
    ]), undefined, viewer('Europe/London'));

    expect(byTestId('event-voting-cutoff')?.textContent).toContain('Sun 20 Dec 2026, 6:00 PM');
  });

  it('shows the voting cutoff absolute in an America/New_York viewer zone', () => {
    configure(of([
      event({
        id: 2,
        title: 'Voting event',
        votingConfig: {
          votingCutoff: '2026-12-20T18:00:00Z',
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true,
          consensusRule: 'MOST_VOTES',
          earlyEndEnabled: true,
          tieBreak: 'EARLIEST'
        }
      })
    ]), undefined, viewer('America/New_York'));

    expect(byTestId('event-voting-cutoff')?.textContent).toContain('Sun 20 Dec 2026, 1:00 PM');
  });
});
