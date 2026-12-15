import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {RouterTestingModule} from '@angular/router/testing';
import {Observable, of, Subject, throwError} from 'rxjs';
import {EventsComponent} from './events.component';
import {EventsService} from '../../services/events.service';
import {AuthService} from '../../services/auth.service';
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
    createdById: 5,
    createdByName: 'Alice',
    createdAt: '2026-12-13T18:30:00',
    votingConfig: null,
    dates: [],
    defaultDateId: null,
    confirmedDateId: null,
    ...overrides
  });

  function configure(
    events: Observable<EventSummary[]>,
    claims: {groupName?: string; groupId?: number} | null = {groupName: 'MyGroup', groupId: 7},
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

  it('shows the location and time on each card', () => {
    const timed = event({
      id: 2,
      title: 'Timed',
      location: 'The Blue Door',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00'
    });
    const allDay = event({id: 1, title: 'All day', location: null, allDay: true});

    configure(of([timed, allDay]));

    const locations = allByTestId('event-location');
    expect(locations.length).toBe(1);
    expect(locations[0].textContent).toContain('The Blue Door');

    const times = allByTestId('event-time');
    expect(times.length).toBe(2);
    expect(times[0].textContent).toContain('19:30 – 22:00');
    expect(times[1].textContent).toContain('All day');
  });

  it('shows the voting cutoff only on events with voting', () => {
    const cutoff = '2026-12-20T18:00:00Z';
    configure(of([
      event({
        id: 2,
        title: 'Voting event',
        votingConfig: {
          votingCutoff: cutoff,
          responseOptions: ['Yes', 'No'],
          resolutionMode: 'AUTOMATIC',
          membersCanAddDates: true
        }
      }),
      event({id: 1, title: 'Plain event', votingConfig: null})
    ]));

    const cutoffs = allByTestId('event-voting-cutoff');
    expect(cutoffs.length).toBe(1);
    expect(cutoffs[0].textContent).toContain('Voting closes');
    expect(cutoffs[0].textContent).toContain(formatVotingCutoff(cutoff));
    expect(cutoffs[0].textContent).toContain('2026');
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
});
