import {Component} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {HttpErrorResponse} from '@angular/common/http';
import {RouterTestingHarness, RouterTestingModule} from '@angular/router/testing';
import {Observable, of, Subject, throwError} from 'rxjs';
import {EventDetailsComponent} from './event-details.component';
import {DateAvailabilityComponent} from '../date-availability/date-availability.component';
import {EventsService} from '../../../services/events.service';
import {AvailabilityService} from '../../../services/availability.service';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {AvailabilitySummary} from '../../../models/availability/availability.models';
import {EventSummary, VotingConfig} from '../../../models/events/event.models';
import {ActiveMember} from '../../../models/groups/group.models';
import {formatVotingCutoff} from '../../../utilities/event-time';

@Component({template: ''})
class StubComponent {
}

describe('EventDetailsComponent', () => {
  let eventsService: jasmine.SpyObj<EventsService>;
  let availabilityService: jasmine.SpyObj<AvailabilityService>;

  const ACTIVE_MEMBER = {id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'};

  const event = (overrides: Partial<EventSummary> = {}): EventSummary => ({
    id: 12,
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

  const votingConfig = (overrides: Partial<VotingConfig> = {}): VotingConfig => ({
    votingCutoff: futureCutoff(),
    responseOptions: ['Yes', 'Maybe', 'No'],
    responseOptionIds: [101, 102, 103],
    resolutionMode: 'AUTOMATIC',
    membersCanAddDates: true,
    consensusRule: 'MOST_VOTES',
    earlyEndEnabled: true,
    tieBreak: 'EARLIEST',
    ...overrides
  });

  function futureCutoff(): string {
    return new Date(Date.now() + 24 * 60 * 60 * 1000).toISOString();
  }

  function pastCutoff(): string {
    return new Date(Date.now() - 60 * 60 * 1000).toISOString();
  }

  function dateInDays(days: number): string {
    const date = new Date();
    date.setDate(date.getDate() + days);
    const pad = (value: number): string => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
  }

  function emptySummary(): AvailabilitySummary {
    return {from: '', to: '', members: []};
  }

  async function render(
    result: Observable<EventSummary>,
    url = '/page/7/events/12',
    availability: Observable<AvailabilitySummary> = of(emptySummary()),
    activeMember: ActiveMember = ACTIVE_MEMBER
  ): Promise<RouterTestingHarness> {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['get', 'vote', 'addDate', 'confirm', 'rsvp', 'cancel']);
    eventsService.get.and.returnValue(result);
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    availabilityService.summary.and.returnValue(availability);

    TestBed.configureTestingModule({
      declarations: [EventDetailsComponent, DateAvailabilityComponent, StubComponent],
      imports: [CommonModule, RouterTestingModule.withRoutes([
        {path: 'page/:groupId/events/:eventId', component: EventDetailsComponent},
        {path: '', component: StubComponent}
      ])],
      providers: [
        {provide: EventsService, useValue: eventsService},
        {provide: AvailabilityService, useValue: availabilityService},
        {
          provide: AuthService,
          useValue: {claims: () => ({groupName: 'MyGroup', groupId: 7})} as unknown as AuthService
        },
        {
          provide: MemberSessionService,
          useValue: {
            activeMember$: of(activeMember),
            currentMember: () => activeMember
          } as unknown as MemberSessionService
        }
      ]
    });

    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    harness.detectChanges();
    return harness;
  }

  function query(harness: RouterTestingHarness, selector: string): HTMLElement | null {
    return (harness.routeNativeElement as HTMLElement | null)
      ?.querySelector(selector) as HTMLElement | null;
  }

  function queryAll(harness: RouterTestingHarness, selector: string): HTMLElement[] {
    return Array.from((harness.routeNativeElement as HTMLElement | null)
      ?.querySelectorAll(selector) ?? []) as HTMLElement[];
  }

  function byTestId(harness: RouterTestingHarness, testId: string): HTMLElement | null {
    return query(harness, `[data-testid="${testId}"]`);
  }

  it('renders the title, description, creator, date and status badge', async () => {
    const harness = await render(of(event()));

    expect(byTestId(harness, 'event-details-title')?.textContent).toContain('Games night');
    expect(byTestId(harness, 'event-details-description')?.textContent).toContain('Bring snacks');
    expect(byTestId(harness, 'event-details-creator')?.textContent).toContain('Alice');
    expect(byTestId(harness, 'event-details-date')?.textContent).toContain('2026');
    expect(byTestId(harness, 'event-details-status')?.textContent).toContain('Proposed');
  });

  it('shows the scheduled date and all-day label for an all-day event', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      allDay: true,
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    const scheduled = byTestId(harness, 'event-details-scheduled-date')?.textContent ?? '';
    expect(scheduled).toContain('All day');
    expect(scheduled).toContain(String(new Date(date + 'T00:00:00').getFullYear()));
  });

  it('shows the scheduled date and start and end time range', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      id: 12,
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    const scheduled = byTestId(harness, 'event-details-scheduled-date')?.textContent ?? '';
    expect(scheduled).toContain('7:30 PM – 10:00 PM');
    expect(scheduled).toContain(String(new Date(date + 'T00:00:00').getDate()));
  });

  it('shows the start time only when there is no end time', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      id: 12,
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: null,
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    const scheduled = byTestId(harness, 'event-details-scheduled-date')?.textContent ?? '';
    expect(scheduled).toContain('7:30 PM');
    expect(scheduled).not.toContain('–');
  });

  it('shows no date, all-day or time text for an undated event', async () => {
    const harness = await render(of(event({status: 'PROPOSED', dates: [], votingConfig: null})));

    expect(byTestId(harness, 'event-details-dates')).toBeNull();
    expect(byTestId(harness, 'event-details-scheduled-date')).toBeNull();
    const detailsText = byTestId(harness, 'event-details')?.textContent ?? '';
    expect(detailsText).not.toContain('All day');
    expect(detailsText).not.toContain('7:30 PM');
  });

  it('shows a single-date confirmed event with no voting UI', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      votingConfig: null,
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    expect(byTestId(harness, 'event-details-scheduled-date')).not.toBeNull();
    expect(byTestId(harness, 'event-details-voting')).toBeNull();
    expect(byTestId(harness, 'event-details-candidate-dates')).toBeNull();
    expect(byTestId(harness, 'event-details-vote-buttons')).toBeNull();
    expect(byTestId(harness, 'event-details-add-date')).toBeNull();
  });

  it('lists candidate dates with their time label, grouped votes and availability', async () => {
    const first = dateInDays(5);
    const second = dateInDays(6);
    const summary: AvailabilitySummary = {
      from: first,
      to: second,
      members: [
        {memberId: 1, displayName: 'Alice', days: [
          {date: first, status: 'FREE', windows: []},
          {date: second, status: 'BUSY', windows: []}
        ]},
        {memberId: 2, displayName: 'Bob', days: [
          {date: first, status: 'PARTIAL', windows: []},
          {date: second, status: 'NONE', windows: []}
        ]}
      ]
    };
    const harness = await render(of(event({
      status: 'PROPOSED',
      allDay: true,
      votingConfig: votingConfig(),
      dates: [
        {id: 21, date: first, addedByName: 'Alice', votes: [
          {memberId: 41, memberName: 'Zoe', optionId: 101},
          {memberId: 42, memberName: 'Bob', optionId: 102}
        ]},
        {id: 22, date: second, addedByName: 'Bob', votes: []}
      ]
    })), '/page/7/events/12', of(summary));

    expect(availabilityService.summary).toHaveBeenCalledWith('MyGroup', first, second, 'UTC');

    const candidateDates = queryAll(harness, '[data-testid="event-details-candidate-date"]');
    expect(candidateDates.length).toBe(2);
    expect(candidateDates[0].textContent).toContain('All day');
    expect(candidateDates[0].textContent).toContain('Added by Alice');

    const availabilities = queryAll(harness, '[data-testid="date-availability"]');
    expect(availabilities.length).toBe(2);
    expect(availabilities[0].textContent).toContain('Alice');
    expect(availabilities[0].textContent).toContain('free');
    expect(availabilities[1].textContent).toContain('Bob');
    expect(availabilities[1].textContent).toContain('no info');

    const firstYesGroup = byTestId(harness, 'event-details-vote-group-21-0')?.textContent ?? '';
    expect(firstYesGroup).toContain('Yes:');
    expect(firstYesGroup).toContain('Zoe');
    const firstMaybeGroup = byTestId(harness, 'event-details-vote-group-21-1')?.textContent ?? '';
    expect(firstMaybeGroup).toContain('Maybe:');
    expect(firstMaybeGroup).toContain('Bob');
    const firstNoGroup = byTestId(harness, 'event-details-vote-group-21-2')?.textContent ?? '';
    expect(firstNoGroup).toContain('No votes yet');
  });


  it('requests the availability summary in the active member viewer zone', async () => {
    const date = dateInDays(5);
    const harness = await render(
      of(event({
        status: 'PROPOSED',
        votingConfig: votingConfig(),
        dates: [{id: 21, date, addedByName: 'Alice', votes: []}]
      })),
      '/page/7/events/12',
      of(emptySummary()),
      {...ACTIVE_MEMBER, timeZone: 'Asia/Tokyo'});

    expect(availabilityService.summary).toHaveBeenCalledWith('MyGroup', date, date, 'Asia/Tokyo');
    expect(queryAll(harness, '[data-testid="date-availability"]').length).toBe(1);
  });

  it('shows the event response options as vote buttons and calls vote with the right option', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'PROPOSED',
      votingConfig: votingConfig({responseOptions: ['In', 'Out'], responseOptionIds: [201, 202]}),
      dates: [{id: 21, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.vote.and.returnValue(of(currentEvent));

    const buttons = queryAll(harness, '[data-testid^="event-details-vote-option-"]');
    expect(buttons.map(button => button.textContent?.trim())).toEqual(['In', 'Out']);

    buttons[1].click();
    harness.detectChanges();

    expect(eventsService.vote).toHaveBeenCalledWith('MyGroup', 12, 21, 202);
    expect(eventsService.get).toHaveBeenCalledTimes(2);
  });

  it('shows the acting member vote as selected', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig(),
      dates: [{
        id: 21,
        date,
        addedByName: 'Alice',
        votes: [{memberId: 41, memberName: 'Zoe', optionId: 102}]
      }]
    })));

    const yes = byTestId(harness, 'event-details-vote-option-21-0');
    const maybe = byTestId(harness, 'event-details-vote-option-21-1');
    const no = byTestId(harness, 'event-details-vote-option-21-2');

    expect(yes?.getAttribute('aria-pressed')).toBe('false');
    expect(maybe?.getAttribute('aria-pressed')).toBe('true');
    expect(no?.getAttribute('aria-pressed')).toBe('false');
  });

  it('shows the add-date control when members can add dates and voting is open', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({membersCanAddDates: true}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(byTestId(harness, 'event-details-add-date')).not.toBeNull();
    expect(byTestId(harness, 'event-details-voting-closed')).toBeNull();
  });

  it('hides the add-date control when members cannot add dates', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({membersCanAddDates: false}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(byTestId(harness, 'event-details-add-date')).toBeNull();
  });

  it('shows a closed state and hides add-date and vote controls after the cutoff', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({votingCutoff: pastCutoff(), membersCanAddDates: true}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(byTestId(harness, 'event-details-voting-closed')?.textContent).toContain('Voting is closed');
    expect(byTestId(harness, 'event-details-voting-cutoff')?.textContent).toContain('Voting closed');
    expect(byTestId(harness, 'event-details-add-date')).toBeNull();
    expect(byTestId(harness, 'event-details-vote-buttons')).toBeNull();
  });

  it('calls the service to add a date and reloads the event', async () => {
    const currentEvent = event({
      status: 'PROPOSED',
      votingConfig: votingConfig({membersCanAddDates: true}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    });
    const harness = await render(of(currentEvent));
    eventsService.addDate.and.returnValue(of(currentEvent));

    const input = byTestId(harness, 'event-details-add-date-input') as HTMLInputElement;
    input.value = '2027-01-20';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-add-date-submit') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.addDate).toHaveBeenCalledWith('MyGroup', 12, '2027-01-20');
    expect(eventsService.get).toHaveBeenCalledTimes(2);
  });


  it('keeps the event visible without a loading state while reloading after a vote', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'PROPOSED',
      votingConfig: votingConfig(),
      dates: [{id: 21, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    const reload = new Subject<EventSummary>();
    eventsService.get.and.returnValue(reload.asObservable());
    eventsService.vote.and.returnValue(of(currentEvent));

    (byTestId(harness, 'event-details-vote-option-21-0') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details')).not.toBeNull();
    expect(byTestId(harness, 'event-details-loading')).toBeNull();

    reload.next(currentEvent);
    reload.complete();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details')).not.toBeNull();
    expect(eventsService.get).toHaveBeenCalledTimes(2);
  });

  it('rejects a past or too-far date before calling the service', async () => {
    const currentEvent = event({
      status: 'PROPOSED',
      votingConfig: votingConfig({membersCanAddDates: true}),
      dates: [{id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    const input = byTestId(harness, 'event-details-add-date-input') as HTMLInputElement;
    expect(input.getAttribute('min')).not.toBeNull();
    expect(input.getAttribute('max')).not.toBeNull();

    input.value = dateInDays(-1);
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-add-date-submit') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.addDate).not.toHaveBeenCalled();
    expect(byTestId(harness, 'event-details-add-date-error')?.textContent)
      .toContain('Candidate dates must be today or later');

    input.value = dateInDays(366);
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-add-date-submit') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.addDate).not.toHaveBeenCalled();
    expect(byTestId(harness, 'event-details-add-date-error')?.textContent)
      .toContain('Candidate dates must be within 365 days');
  });

  it('shows a short message when adding a date is forbidden', async () => {
    const currentEvent = event({
      status: 'PROPOSED',
      votingConfig: votingConfig({membersCanAddDates: true}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    });
    const harness = await render(of(currentEvent));
    eventsService.addDate.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 403,
      error: 'Members cannot add dates to this event'
    })));

    const input = byTestId(harness, 'event-details-add-date-input') as HTMLInputElement;
    input.value = '2027-01-20';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-add-date-submit') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details-add-date-error')?.textContent)
      .toContain('Members cannot add dates to this event');
  });

  it('shows a short message when a vote is rejected after the cutoff', async () => {
    const currentEvent = event({
      status: 'PROPOSED',
      votingConfig: votingConfig(),
      dates: [{id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.vote.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409,
      error: 'Voting has closed for this event'
    })));

    (byTestId(harness, 'event-details-vote-option-21-0') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details-vote-error')?.textContent)
      .toContain('Voting has closed for this event');
  });

  it('shows that no location was given', async () => {
    const harness = await render(of(event({location: null})));

    expect(byTestId(harness, 'event-details-no-location')?.textContent).toContain('No location');
    expect(byTestId(harness, 'event-details-location')).toBeNull();
  });

  it('renders a location containing HTML as plain text', async () => {
    const harness = await render(of(event({location: '<img src=x onerror=alert(1)>'})));

    const location = byTestId(harness, 'event-details-location');
    expect(location?.textContent).toContain('<img src=x onerror=alert(1)>');
    expect(location?.querySelector('img')).toBeNull();
  });

  it('shows the voting cutoff, options, resolution and add-dates setting', async () => {
    const cutoff = new Date(Date.now() + 2 * 60 * 60 * 1000).toISOString();
    const harness = await render(of(event({
      votingConfig: {
        votingCutoff: cutoff,
        responseOptions: ['Yes', 'Maybe', 'No'],
        responseOptionIds: [101, 102, 103],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false,
        consensusRule: 'MOST_VOTES',
        earlyEndEnabled: true,
        tieBreak: 'EARLIEST'
      }
    })));

    expect(byTestId(harness, 'event-details-voting')).not.toBeNull();
    const cutoffLabel = byTestId(harness, 'event-details-voting-cutoff')?.textContent ?? '';
    expect(cutoffLabel).toContain(formatVotingCutoff(cutoff));
    expect(cutoffLabel).toContain('Voting closes in 2 hours');

    const options = Array.from(
      (harness.routeNativeElement as HTMLElement)
        .querySelectorAll('[data-testid^="event-details-voting-option-"]')
    ).map(element => element.textContent?.trim());
    expect(options).toEqual(['Yes', 'Maybe', 'No']);
    expect(byTestId(harness, 'event-details-voting-resolution')?.textContent).toContain('Manual');
    expect(byTestId(harness, 'event-details-voting-members-can-add')?.textContent).toContain('No');
  });

  it('shows automatic resolution and members can add dates by default', async () => {
    const harness = await render(of(event({
      votingConfig: {
        votingCutoff: '2026-12-20T18:00:00Z',
        responseOptions: ['Yes', 'No'],
        responseOptionIds: [101, 102],
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true,
        consensusRule: 'MOST_VOTES',
        earlyEndEnabled: true,
        tieBreak: 'EARLIEST'
      }
    })));

    expect(byTestId(harness, 'event-details-voting-resolution')?.textContent).toContain('Automatic');
    expect(byTestId(harness, 'event-details-voting-members-can-add')?.textContent).toContain('Yes');
  });

  it('renders a malicious voting option label as text', async () => {
    const harness = await render(of(event({
      votingConfig: {
        votingCutoff: futureCutoff(),
        responseOptions: ['Yes', '<script>alert(1)</script>'],
        responseOptionIds: [101, 102],
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true,
        consensusRule: 'MOST_VOTES',
        earlyEndEnabled: true,
        tieBreak: 'EARLIEST'
      }
    })));

    const options = byTestId(harness, 'event-details-voting-options');
    expect(options?.textContent).toContain('<script>alert(1)</script>');
    expect(options?.querySelector('script')).toBeNull();
  });

  it('shows no voting section when the event has no voting config', async () => {
    const harness = await render(of(event({votingConfig: null})));

    expect(byTestId(harness, 'event-details-voting')).toBeNull();
  });

  it('shows the not-found message for a 404', async () => {
    const harness = await render(throwError(() => new HttpErrorResponse({status: 404})));

    expect(byTestId(harness, 'event-details-not-found')).not.toBeNull();
    expect(byTestId(harness, 'event-details')).toBeNull();
  });

  it('shows an error and reloads on retry', async () => {
    const harness = await render(throwError(() => new HttpErrorResponse({status: 500})));

    expect(byTestId(harness, 'event-details-error')).not.toBeNull();

    eventsService.get.and.returnValue(of(event()));
    ((byTestId(harness, 'event-details-error') as HTMLElement)
      .querySelector('button') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.get).toHaveBeenCalledTimes(2);
    expect(byTestId(harness, 'event-details-error')).toBeNull();
    expect(byTestId(harness, 'event-details-title')?.textContent).toContain('Games night');
  });

  it('shows confirm buttons to the proposer on a proposed manual event', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(byTestId(harness, 'event-details-confirm-21')?.textContent).toContain('Confirm this date');
    expect(byTestId(harness, 'event-details-confirm-22')?.textContent).toContain('Confirm this date');
  });

  it('hides confirm buttons on an automatic event even for the proposer', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      votingConfig: votingConfig({resolutionMode: 'AUTOMATIC'}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(queryAll(harness, '[data-testid^="event-details-confirm-"]')).toEqual([]);
  });

  it('hides confirm buttons from a non-proposer', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      createdById: 5,
      createdByName: 'Alice',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(queryAll(harness, '[data-testid^="event-details-confirm-"]')).toEqual([]);
  });

  it('shows the locked date and method label without voting controls once confirmed', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      confirmedDateId: 11,
      confirmedAt: '2026-12-14T10:15:00Z',
      resolutionMethod: 'CUTOFF',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      dates: [
        {id: 11, date, addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(byTestId(harness, 'event-details-scheduled-date')).not.toBeNull();
    expect(byTestId(harness, 'event-details-resolution-method')?.textContent).toContain('Most votes');
    expect(byTestId(harness, 'event-details-vote-buttons')).toBeNull();
    expect(byTestId(harness, 'event-details-add-date')).toBeNull();
    expect(byTestId(harness, 'event-details-candidate-dates')).toBeNull();
    expect(queryAll(harness, '[data-testid^="event-details-confirm-"]')).toEqual([]);
  });

  it('shows the confirmed-by-proposer label for a manually confirmed event', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      resolutionMethod: 'MANUAL',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    expect(byTestId(harness, 'event-details-resolution-method')?.textContent)
      .toContain('Confirmed by the proposer');
  });

  it('shows the no-consensus method label for a confirmed event', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      resolutionMethod: 'NO_CONSENSUS',
      votingConfig: votingConfig({resolutionMode: 'AUTOMATIC', consensusRule: 'ALL_YES'}),
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    expect(byTestId(harness, 'event-details-resolution-method')?.textContent)
      .toContain('No date had everyone\'s yes; default date used');
  });

  it('shows the leading badge on the leading date in manual mode', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      leadingDateId: 22,
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    const badges = queryAll(harness, '[data-testid="event-details-leading-badge"]');
    expect(badges.length).toBe(1);
    expect(badges[0].textContent?.trim()).toBe('Leading');
    expect(badges[0].closest('[data-testid="event-details-candidate-date"]')
      ?.getAttribute('data-date-id')).toBe('22');
  });

  it('does not show a leading badge outside manual proposed events', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({resolutionMode: 'AUTOMATIC'}),
      leadingDateId: 22,
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(queryAll(harness, '[data-testid="event-details-leading-badge"]').length).toBe(0);
  });

  it('shows the waiting message for a manual event past its cutoff and keeps confirm available', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      votingConfig: votingConfig({resolutionMode: 'MANUAL', votingCutoff: pastCutoff()}),
      dates: [
        {id: 21, date: dateInDays(5), addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ]
    })));

    expect(byTestId(harness, 'event-details-voting-waiting')?.textContent)
      .toContain('Voting closed, waiting for the proposer to confirm a date');
    expect(byTestId(harness, 'event-details-voting-closed')).toBeNull();
    expect(byTestId(harness, 'event-details-confirm-21')).not.toBeNull();
  });

  it('confirms a candidate date through the service and reloads the event', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'PROPOSED',
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      dates: [{id: 21, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.confirm.and.returnValue(of(currentEvent));

    (byTestId(harness, 'event-details-confirm-21') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.confirm).toHaveBeenCalledWith('MyGroup', 12, 21);
    expect(eventsService.get).toHaveBeenCalledTimes(2);
  });

  it('shows a short message when confirming a date is rejected', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'PROPOSED',
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      dates: [{id: 21, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.confirm.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 403,
      error: 'Only the proposer can confirm a date'
    })));

    (byTestId(harness, 'event-details-confirm-21') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details-confirm-error')?.textContent)
      .toContain('Only the proposer can confirm a date');
  });

  it('shows the locked RSVP note and no RSVP controls on a proposed event', async () => {
    const harness = await render(of(event({status: 'PROPOSED'})));

    expect(byTestId(harness, 'event-details-rsvp-locked')?.textContent)
      .toContain('RSVPs open once the date is locked');
    expect(byTestId(harness, 'event-details-rsvp')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-going')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-maybe')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-not-going')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
  });

  it('shows RSVP controls and hides the locked note on a confirmed event', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    })));

    expect(byTestId(harness, 'event-details-rsvp')).not.toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-locked')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-going')?.textContent?.trim()).toBe('Going');
    expect(byTestId(harness, 'event-details-rsvp-maybe')?.textContent?.trim()).toBe('Maybe');
    expect(byTestId(harness, 'event-details-rsvp-not-going')?.textContent?.trim()).toBe('Not going');
    expect(byTestId(harness, 'event-details-rsvp-guests')).not.toBeNull();
  });

  it('shows an existing response read-only until Edit is clicked', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}],
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'MAYBE',
        guestCount: 1
      }]
    })));

    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('Your response: Maybe');
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('1 guest');
    expect(byTestId(harness, 'event-details-rsvp-edit')).not.toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-going')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-maybe')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-not-going')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();

    (byTestId(harness, 'event-details-rsvp-edit') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details-rsvp-edit')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-going')?.getAttribute('aria-pressed')).toBe('false');
    expect(byTestId(harness, 'event-details-rsvp-maybe')?.getAttribute('aria-pressed')).toBe('true');
    expect(byTestId(harness, 'event-details-rsvp-not-going')?.getAttribute('aria-pressed')).toBe('false');
    expect((byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement).value).toBe('1');
    expect(byTestId(harness, 'event-details-rsvp-save')).not.toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-cancel')).not.toBeNull();
  });

  it('sends the RSVP for Going with the entered guest count and returns to read-only', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    });
    const after: EventSummary = {
      ...currentEvent,
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 2
      }]
    };
    const harness = await render(of(currentEvent));
    eventsService.rsvp.and.returnValue(of(after));
    eventsService.get.and.returnValue(of(after));

    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    input.value = '2';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-rsvp-going') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).toHaveBeenCalledWith('MyGroup', 12, {status: 'GOING', guestCount: 2});
    expect(eventsService.get).toHaveBeenCalledTimes(2);
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('Your response: Going');
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('2 guests');
    expect(byTestId(harness, 'event-details-rsvp-edit')).not.toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-going')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
  });

  it('sends 0 guests for Not going and hides the editor afterwards', async () => {
    const date = dateInDays(5);
    const before = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}],
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 2
      }]
    });
    const after: EventSummary = {
      ...before,
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'NOT_GOING',
        guestCount: 0
      }]
    };
    const harness = await render(of(before));
    eventsService.rsvp.and.returnValue(of(after));
    eventsService.get.and.returnValue(of(after));

    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
    (byTestId(harness, 'event-details-rsvp-edit') as HTMLButtonElement).click();
    harness.detectChanges();
    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    expect(input.value).toBe('2');
    input.value = '5';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-rsvp-not-going') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).toHaveBeenCalledWith('MyGroup', 12, {
      status: 'NOT_GOING',
      guestCount: 0
    });
    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-edit')).not.toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('Your response: Not going');
  });

  it('saves an edited guest count with the current response status', async () => {
    const date = dateInDays(5);
    const before = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}],
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 2
      }]
    });
    const after: EventSummary = {
      ...before,
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 4
      }]
    };
    const harness = await render(of(before));
    eventsService.rsvp.and.returnValue(of(after));
    eventsService.get.and.returnValue(of(after));

    (byTestId(harness, 'event-details-rsvp-edit') as HTMLButtonElement).click();
    harness.detectChanges();
    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    input.value = '4';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-rsvp-save') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).toHaveBeenCalledWith('MyGroup', 12, {status: 'GOING', guestCount: 4});
    expect(eventsService.get).toHaveBeenCalledTimes(2);
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('4 guests');
    expect(byTestId(harness, 'event-details-rsvp-edit')).not.toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-headcount')?.textContent)
      .toContain('Total headcount: 5');
  });

  it('cancels editing without saving and restores the read-only response', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}],
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 2
      }]
    })));
    eventsService.rsvp.and.returnValue(of(event()));

    (byTestId(harness, 'event-details-rsvp-edit') as HTMLButtonElement).click();
    harness.detectChanges();
    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    input.value = '5';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-rsvp-cancel') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).not.toHaveBeenCalled();
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('2 guests');
    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-edit')).not.toBeNull();
  });

  it('allows changing a Not going response to Going with guests while editing', async () => {
    const date = dateInDays(5);
    const before = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}],
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'NOT_GOING',
        guestCount: 0
      }]
    });
    const after: EventSummary = {
      ...before,
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 3
      }]
    };
    const harness = await render(of(before));
    eventsService.rsvp.and.returnValue(of(after));
    eventsService.get.and.returnValue(of(after));

    expect(byTestId(harness, 'event-details-rsvp-guests')).toBeNull();
    (byTestId(harness, 'event-details-rsvp-edit') as HTMLButtonElement).click();
    harness.detectChanges();
    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    input.value = '3';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();
    (byTestId(harness, 'event-details-rsvp-going') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).toHaveBeenCalledWith('MyGroup', 12, {status: 'GOING', guestCount: 3});
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('Your response: Going');
    expect(byTestId(harness, 'event-details-rsvp-current-summary')?.textContent)
      .toContain('3 guests');
  });

  it('rejects invalid guest counts before sending an RSVP', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.rsvp.and.returnValue(of(currentEvent));
    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    expect(input.getAttribute('min')).toBe('0');
    expect(input.getAttribute('max')).toBe('10');

    for (const invalid of ['11', '-1', '1.5']) {
      input.value = invalid;
      input.dispatchEvent(new Event('input'));
      harness.detectChanges();
      (byTestId(harness, 'event-details-rsvp-going') as HTMLButtonElement).click();
      harness.detectChanges();

      expect(eventsService.rsvp).not.toHaveBeenCalled();
      expect(byTestId(harness, 'event-details-rsvp-guest-error')?.textContent)
        .toContain('between 0 and 10');
    }
  });

  it('rejects an incomplete numeric guest entry reported as bad input', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.rsvp.and.returnValue(of(currentEvent));
    const input = byTestId(harness, 'event-details-rsvp-guests') as HTMLInputElement;
    Object.defineProperty(input, 'validity', {
      configurable: true,
      value: {badInput: true}
    });
    input.value = '';
    input.dispatchEvent(new Event('input'));
    harness.detectChanges();

    (byTestId(harness, 'event-details-rsvp-going') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).not.toHaveBeenCalled();
    expect(byTestId(harness, 'event-details-rsvp-guest-error')?.textContent)
      .toContain('between 0 and 10');
  });

  it('ignores additional RSVP clicks while a request is in flight', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    const pending = new Subject<EventSummary>();
    eventsService.rsvp.and.returnValue(pending.asObservable());

    const going = byTestId(harness, 'event-details-rsvp-going') as HTMLButtonElement;
    going.click();
    harness.detectChanges();
    expect(going.disabled).toBe(true);

    (byTestId(harness, 'event-details-rsvp-maybe') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.rsvp).toHaveBeenCalledTimes(1);
    expect(eventsService.rsvp).toHaveBeenCalledWith('MyGroup', 12, {
      status: 'GOING',
      guestCount: 0
    });
  });

  it('renders all members responses with guest counts and the headcount', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}],
      rsvps: [
        {memberId: 5, memberName: 'Alice', status: 'GOING', guestCount: 2},
        {memberId: 6, memberName: 'Bob', status: 'MAYBE', guestCount: 1},
        {memberId: 7, memberName: 'Carol', status: 'NOT_GOING', guestCount: 0}
      ]
    })));

    const going = byTestId(harness, 'event-details-rsvp-group-going')?.textContent ?? '';
    expect(going).toContain('Alice');
    expect(going).toContain('+2 guests');
    const maybe = byTestId(harness, 'event-details-rsvp-group-maybe')?.textContent ?? '';
    expect(maybe).toContain('Bob');
    expect(maybe).toContain('+1 guest');
    const notGoing = byTestId(harness, 'event-details-rsvp-group-not-going')?.textContent ?? '';
    expect(notGoing).toContain('Carol');
    expect(byTestId(harness, 'event-details-rsvp-headcount')?.textContent)
      .toContain('Total headcount: 3');
  });

  it('shows the server error message when an RSVP is rejected', async () => {
    const date = dateInDays(5);
    const currentEvent = event({
      status: 'CONFIRMED',
      confirmedDateId: 11,
      dates: [{id: 11, date, addedByName: 'Alice', votes: []}]
    });
    const harness = await render(of(currentEvent));
    eventsService.rsvp.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409,
      error: 'RSVPs open once the date is confirmed'
    })));

    (byTestId(harness, 'event-details-rsvp-going') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details-rsvp-error')?.textContent)
      .toContain('RSVPs open once the date is confirmed');
  });

  it('links back to the events board', async () => {
    const harness = await render(of(event()));

    expect(byTestId(harness, 'event-details-back')?.getAttribute('href')).toBe('/page/7/events');
  });

  it('shows the Edit link to any member on a non-cancelled event', async () => {
    const harness = await render(of(event({createdById: 5, createdByName: 'Alice'})));

    expect(byTestId(harness, 'event-details-edit')?.getAttribute('href'))
      .toBe('/page/7/events/12/edit');
  });

  it('shows the cancel action to any member and cancels only after confirmation', async () => {
    const proposed = event({createdById: 5, createdByName: 'Alice'});
    const cancelled: EventSummary = {
      ...proposed,
      status: 'CANCELLED',
      cancelledAt: '2026-12-14T10:15:00Z',
      cancelledBy: 'Alice',
      archived: false
    };
    const harness = await render(of(proposed));
    eventsService.cancel.and.returnValue(of(cancelled));
    eventsService.get.and.returnValue(of(cancelled));

    const cancelButton = byTestId(harness, 'event-details-cancel-event');
    expect(cancelButton).not.toBeNull();
    cancelButton!.click();
    harness.detectChanges();
    expect(byTestId(harness, 'event-details-cancel-dialog')).not.toBeNull();
    expect(eventsService.cancel).not.toHaveBeenCalled();

    (byTestId(harness, 'event-details-cancel-confirm') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(eventsService.cancel).toHaveBeenCalledWith('MyGroup', 12);
    expect(eventsService.get).toHaveBeenCalledTimes(2);
    expect(byTestId(harness, 'event-details-cancel-dialog')).toBeNull();
    const banner = byTestId(harness, 'event-details-cancelled-banner')?.textContent ?? '';
    expect(banner).toContain('Cancelled by Alice');
    expect(banner).toContain('2026');
    expect(byTestId(harness, 'event-details-status')?.textContent).toContain('Cancelled');
    expect(byTestId(harness, 'event-details-cancel-event')).toBeNull();
  });

  it('dismissing the cancel dialog sends no request', async () => {
    const harness = await render(of(event()));

    (byTestId(harness, 'event-details-cancel-event') as HTMLButtonElement).click();
    harness.detectChanges();
    expect(byTestId(harness, 'event-details-cancel-dialog')).not.toBeNull();

    (byTestId(harness, 'event-details-cancel-dismiss') as HTMLButtonElement).click();
    harness.detectChanges();

    expect(byTestId(harness, 'event-details-cancel-dialog')).toBeNull();
    expect(eventsService.cancel).not.toHaveBeenCalled();
  });

  it('ignores additional cancel confirmations while the request is in flight', async () => {
    const proposed = event();
    const harness = await render(of(proposed));
    const pending = new Subject<EventSummary>();
    eventsService.cancel.and.returnValue(pending.asObservable());

    (byTestId(harness, 'event-details-cancel-event') as HTMLButtonElement).click();
    harness.detectChanges();
    const confirm = byTestId(harness, 'event-details-cancel-confirm') as HTMLButtonElement;
    confirm.click();
    harness.detectChanges();

    expect(confirm.disabled).toBe(true);
    expect(byTestId(harness, 'event-details-cancel-dismiss')?.hasAttribute('disabled')).toBe(true);
    confirm.click();
    harness.detectChanges();

    expect(eventsService.cancel).toHaveBeenCalledTimes(1);
    expect(eventsService.cancel).toHaveBeenCalledWith('MyGroup', 12);
  });

  it('shows a cancelled banner and hides voting, add-date, confirm and RSVP controls', async () => {
    const date = dateInDays(5);
    const harness = await render(of(event({
      status: 'CANCELLED',
      cancelledAt: '2026-12-14T10:15:00Z',
      cancelledBy: 'Bob',
      archived: false,
      createdById: ACTIVE_MEMBER.id,
      createdByName: 'Zoe',
      votingConfig: votingConfig({resolutionMode: 'MANUAL'}),
      confirmedDateId: 11,
      resolutionMethod: 'CUTOFF',
      dates: [
        {id: 11, date, addedByName: 'Alice', votes: []},
        {id: 22, date: dateInDays(6), addedByName: 'Alice', votes: []}
      ],
      rsvps: [{
        memberId: ACTIVE_MEMBER.id,
        memberName: ACTIVE_MEMBER.displayName,
        status: 'GOING',
        guestCount: 1
      }]
    })));

    const banner = byTestId(harness, 'event-details-cancelled-banner')?.textContent ?? '';
    expect(banner).toContain('Cancelled by Bob');
    expect(banner).toContain('2026');
    expect(byTestId(harness, 'event-details-status')?.textContent).toContain('Cancelled');
    expect(byTestId(harness, 'event-details-cancel-event')).toBeNull();
    expect(byTestId(harness, 'event-details-edit')).toBeNull();
    expect(byTestId(harness, 'event-details-voting')).toBeNull();
    expect(byTestId(harness, 'event-details-vote-buttons')).toBeNull();
    expect(byTestId(harness, 'event-details-add-date')).toBeNull();
    expect(byTestId(harness, 'event-details-candidate-dates')).toBeNull();
    expect(queryAll(harness, '[data-testid^="event-details-confirm-"]')).toEqual([]);
    expect(byTestId(harness, 'event-details-rsvp')).toBeNull();
    expect(byTestId(harness, 'event-details-rsvp-locked')).toBeNull();
    expect(byTestId(harness, 'event-details-scheduled-date')?.textContent).toContain('All day');
  });

  it('shows a confirmed timed event in the viewer timezone with date rollover', async () => {
    const harness = await render(of(event({
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      confirmedDateId: 11,
      dates: [{id: 11, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    })), undefined, undefined, {...ACTIVE_MEMBER, timeZone: 'Europe/London'});

    expect(byTestId(harness, 'event-details-scheduled-date')?.textContent)
      .toContain('Fri 16 Jan 2026 · 12:30 AM – 3:00 AM');
  });

  it('shows the same confirmed timed event unchanged in its own timezone', async () => {
    const harness = await render(of(event({
      status: 'CONFIRMED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      confirmedDateId: 11,
      dates: [{id: 11, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    })), undefined, undefined, {...ACTIVE_MEMBER, timeZone: 'America/New_York'});

    expect(byTestId(harness, 'event-details-scheduled-date')?.textContent)
      .toContain('Thu 15 Jan 2026 · 7:30 PM – 10:00 PM');
  });

  it('shows an all-day event as all-day on its original date for every viewer zone', async () => {
    for (const zone of ['Europe/London', 'Asia/Tokyo']) {
      TestBed.resetTestingModule();
      const harness = await render(of(event({
        status: 'CONFIRMED',
        allDay: true,
        timeZone: null,
        confirmedDateId: 11,
        dates: [{id: 11, date: '2026-01-15', addedByName: 'Alice', votes: []}]
      })), undefined, undefined, {...ACTIVE_MEMBER, timeZone: zone});

      expect(byTestId(harness, 'event-details-scheduled-date')?.textContent)
        .toContain('Thu 15 Jan 2026 · All day');
    }
  });

  it('shows a proposed candidate date converted into the viewer timezone', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00',
      timeZone: 'America/New_York',
      dates: [{id: 11, date: '2026-01-15', addedByName: 'Alice', votes: []}]
    })), undefined, undefined, {...ACTIVE_MEMBER, timeZone: 'Europe/London'});

    expect(byTestId(harness, 'event-details-candidate-date-label')?.textContent)
      .toContain('Fri 16 Jan 2026 · 12:30 AM – 3:00 AM');
  });

  it('shows the voting cutoff absolute in the Europe/London viewer zone', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({votingCutoff: '2026-12-20T18:00:00Z'})
    })), undefined, undefined, {...ACTIVE_MEMBER, timeZone: 'Europe/London'});

    expect(byTestId(harness, 'event-details-voting-cutoff')?.textContent)
      .toContain('Sun 20 Dec 2026, 6:00 PM');
  });

  it('shows the voting cutoff absolute in the America/New_York viewer zone', async () => {
    const harness = await render(of(event({
      status: 'PROPOSED',
      votingConfig: votingConfig({votingCutoff: '2026-12-20T18:00:00Z'})
    })), undefined, undefined, {...ACTIVE_MEMBER, timeZone: 'America/New_York'});

    expect(byTestId(harness, 'event-details-voting-cutoff')?.textContent)
      .toContain('Sun 20 Dec 2026, 1:00 PM');
  });
});
