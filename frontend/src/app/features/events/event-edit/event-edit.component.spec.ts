import {Component} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {HttpErrorResponse} from '@angular/common/http';
import {ReactiveFormsModule} from '@angular/forms';
import {Router} from '@angular/router';
import {RouterTestingHarness, RouterTestingModule} from '@angular/router/testing';
import {Observable, of, throwError} from 'rxjs';
import {EventEditComponent} from './event-edit.component';
import {InfoTooltipComponent} from '../info-tooltip/info-tooltip.component';
import {EventsService} from '../../../services/events.service';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {browserTimeZone} from '../../../utilities/timezones';
import {dateValueInZone, timeValueInZone} from '../../../utilities/event-time';
import {EventSummary, UpdateEventRequest, VotingConfig} from '../../../models/events/event.models';

@Component({template: ''})
class StubComponent {
}

describe('EventEditComponent', () => {
  let eventsService: jasmine.SpyObj<EventsService>;

  const event = (overrides: Partial<EventSummary> = {}): EventSummary => ({
    id: 12,
    title: 'Games night',
    description: 'Bring snacks',
    status: 'PROPOSED',
    location: 'The Blue Door',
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

  function futureDate(days: number, hour = 18, minute = 0): Date {
    const date = new Date();
    date.setDate(date.getDate() + days);
    date.setHours(hour, minute, 0, 0);
    return date;
  }

  function pastDate(): Date {
    const date = new Date();
    date.setHours(date.getHours() - 2, 0, 0, 0);
    return date;
  }

  function dateValue(date: Date): string {
    const pad = (value: number): string => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
  }

  function timeValue(date: Date): string {
    const pad = (value: number): string => String(value).padStart(2, '0');
    return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  }

  function votingConfig(overrides: Partial<VotingConfig> = {}): VotingConfig {
    return {
      votingCutoff: futureDate(3).toISOString(),
      responseOptions: ['Yes', 'No'],
      responseOptionIds: [101, 102],
      resolutionMode: 'AUTOMATIC',
      membersCanAddDates: true,
      consensusRule: 'MOST_VOTES',
      earlyEndEnabled: true,
      tieBreak: 'EARLIEST',
      ...overrides
    };
  }

  function render(result: Observable<EventSummary>,
                  memberZone: string = browserTimeZone()): Promise<RouterTestingHarness> {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['get', 'update']);
    eventsService.get.and.returnValue(result);
    eventsService.update.and.returnValue(of(event()));

    TestBed.configureTestingModule({
      declarations: [EventEditComponent, InfoTooltipComponent, StubComponent],
      imports: [
        CommonModule,
        ReactiveFormsModule,
        RouterTestingModule.withRoutes([
          {path: 'page/:groupId/events/:eventId/edit', component: EventEditComponent},
          {path: '', component: StubComponent}
        ])
      ],
      providers: [
        {provide: EventsService, useValue: eventsService},
        {
          provide: AuthService,
          useValue: {claims: () => ({groupName: 'MyGroup', groupId: 7})} as unknown as AuthService
        },
        {
          provide: MemberSessionService,
          useValue: {
            activeMember$: of({id: 5, groupId: 7, displayName: 'Alice', timeZone: memberZone}),
            currentMember: () => ({id: 5, groupId: 7, displayName: 'Alice', timeZone: memberZone})
          }
        }
      ]
    });

    return RouterTestingHarness.create()
      .then(async harness => {
        await harness.navigateByUrl('/page/7/events/12/edit');
        harness.detectChanges();
        return harness;
      });
  }

  function byTestId(harness: RouterTestingHarness, testId: string): HTMLElement | null {
    return (harness.routeNativeElement as HTMLElement | null)
      ?.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  function inputValue(harness: RouterTestingHarness, testId: string): string {
    return (byTestId(harness, testId) as HTMLInputElement | HTMLTextAreaElement)?.value ?? '';
  }

  function typeInto(harness: RouterTestingHarness, testId: string, value: string): void {
    const field = byTestId(harness, testId) as HTMLInputElement | HTMLTextAreaElement;
    field.value = value;
    field.dispatchEvent(new Event('input'));
    harness.detectChanges();
  }

  function click(harness: RouterTestingHarness, testId: string): void {
    (byTestId(harness, testId) as HTMLElement).click();
    harness.detectChanges();
  }

  function setChecked(harness: RouterTestingHarness, testId: string, checked: boolean): void {
    const checkbox = byTestId(harness, testId) as HTMLInputElement;
    checkbox.checked = checked;
    checkbox.dispatchEvent(new Event('change'));
    harness.detectChanges();
  }

  function save(harness: RouterTestingHarness): void {
    (byTestId(harness, 'event-edit-save') as HTMLButtonElement).click();
    harness.detectChanges();
  }

  it('prefills the form from the loaded proposed event', async () => {
    const cutoff = futureDate(4, 18, 30);
    const harness = await render(of(event({
      allDay: false,
      startTime: '19:30:00',
      endTime: '21:00:00',
      votingConfig: votingConfig({
        votingCutoff: cutoff.toISOString(),
        responseOptions: ['In', 'Maybe', 'Out'],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false
      })
    })));

    expect(inputValue(harness, 'event-edit-title')).toBe('Games night');
    expect(inputValue(harness, 'event-edit-description')).toBe('Bring snacks');
    expect(inputValue(harness, 'event-edit-location')).toBe('The Blue Door');
    expect((byTestId(harness, 'event-edit-all-day') as HTMLInputElement).checked).toBe(false);
    expect(inputValue(harness, 'event-edit-start')).toBe('19:30');
    expect(inputValue(harness, 'event-edit-end')).toBe('21:00');
    expect(inputValue(harness, 'event-edit-voting-cutoff')).toBe(dateValue(cutoff));
    expect(inputValue(harness, 'event-edit-voting-cutoff-time')).toBe(timeValue(cutoff));
    const options = [0, 1, 2].map(index =>
      (byTestId(harness, `event-edit-voting-option-${index}`) as HTMLInputElement).value);
    expect(options).toEqual(['In', 'Maybe', 'Out']);
    expect((byTestId(harness, 'event-edit-voting-resolution-manual') as HTMLInputElement).checked)
      .toBe(true);
    expect((byTestId(harness, 'event-edit-voting-resolution-automatic') as HTMLInputElement).checked)
      .toBe(false);
    expect((byTestId(harness, 'event-edit-voting-members-can-add') as HTMLInputElement).checked)
      .toBe(false);
    expect(byTestId(harness, 'event-edit-vote-reset-warning')).toBeNull();
  });

  it('prefills resolution settings from the event', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig({
        consensusRule: 'ALL_YES',
        earlyEndEnabled: false,
        tieBreak: 'LATEST'
      })
    })));
    click(harness, 'event-edit-voting-advanced-rules-toggle');

    expect((byTestId(harness, 'event-edit-voting-resolution-consensus-all-yes') as HTMLInputElement).checked)
      .toBeTrue();
    expect((byTestId(harness, 'event-edit-voting-resolution-consensus-most-votes') as HTMLInputElement).checked)
      .toBeFalse();
    expect((byTestId(harness, 'event-edit-voting-resolution-early-end') as HTMLInputElement).checked)
      .toBeFalse();
    expect((byTestId(harness, 'event-edit-voting-resolution-early-end') as HTMLInputElement).disabled)
      .toBeFalse();
    expect((byTestId(harness, 'event-edit-voting-resolution-tie-break-latest') as HTMLInputElement).checked)
      .toBeTrue();
    expect((byTestId(harness, 'event-edit-voting-resolution-tie-break-earliest') as HTMLInputElement).checked)
      .toBeFalse();
  });

  it('disables early end with a hint in manual mode on the edit form', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig({resolutionMode: 'MANUAL'})
    })));

    expect((byTestId(harness, 'event-edit-voting-resolution-early-end') as HTMLInputElement).disabled)
      .toBeTrue();
    expect(byTestId(harness, 'event-edit-voting-resolution-early-end-hint')?.textContent)
      .toContain('Early end only applies to automatic resolution.');
  });

  it('saves changed resolution settings without the vote-reset dialog', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig({responseOptions: ['In', 'Out']}),
      dates: [{
        id: 21,
        date: '2027-01-10',
        addedByName: 'Alice',
        votes: [{memberId: 1, memberName: 'Alice', optionId: 101}]
      }]
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    click(harness, 'event-edit-voting-advanced-rules-toggle');
    click(harness, 'event-edit-voting-resolution-consensus-all-yes');
    setChecked(harness, 'event-edit-voting-resolution-early-end', false);
    click(harness, 'event-edit-voting-resolution-tie-break-latest');
    save(harness);

    expect(byTestId(harness, 'event-edit-vote-reset-warning')).toBeNull();
    expect(byTestId(harness, 'event-edit-vote-reset-dialog')).toBeNull();
    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.votingConfig?.consensusRule).toBe('ALL_YES');
    expect(request.votingConfig?.earlyEndEnabled).toBeFalse();
    expect(request.votingConfig?.tieBreak).toBe('LATEST');
    expect(request.votingConfig?.responseOptions).toEqual(['In', 'Out']);
    expect('acknowledgeVoteReset' in request).toBe(false);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('hides the voting config for a confirmed event and saves details only', async () => {
    const harness = await render(of(event({
      status: 'CONFIRMED',
      votingConfig: votingConfig({responseOptions: ['Yes', 'No']})
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    expect(byTestId(harness, 'event-edit-voting')).toBeNull();
    expect(byTestId(harness, 'event-edit-voting-cutoff')).toBeNull();
    expect(byTestId(harness, 'event-edit-voting-options')).toBeNull();
    expect(byTestId(harness, 'event-edit-voting-resolution-manual')).toBeNull();
    expect(byTestId(harness, 'event-edit-voting-members-can-add')).toBeNull();

    typeInto(harness, 'event-edit-title', 'Games night 2');
    typeInto(harness, 'event-edit-location', 'The park');
    save(harness);

    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.title).toBe('Games night 2');
    expect(request.location).toBe('The park');
    expect(request.description).toBe('Bring snacks');
    expect(request.allDay).toBe(true);
    expect(request.votingConfig).toBeUndefined();
    expect('acknowledgeVoteReset' in request).toBe(false);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('saves edited details and voting config for a proposed event', async () => {
    const eventData = event({
      allDay: true,
      votingConfig: votingConfig({
        votingCutoff: futureDate(3).toISOString(),
        responseOptions: ['Yes', 'No'],
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true
      })
    });
    const harness = await render(of(eventData));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    const newCutoffDate = futureDate(6, 20, 15);
    typeInto(harness, 'event-edit-title', 'Games night 2');
    typeInto(harness, 'event-edit-description', 'New description');
    typeInto(harness, 'event-edit-location', 'New place');
    setChecked(harness, 'event-edit-all-day', false);
    typeInto(harness, 'event-edit-start', '19:30');
    typeInto(harness, 'event-edit-end', '22:00');
    typeInto(harness, 'event-edit-voting-cutoff', dateValue(newCutoffDate));
    typeInto(harness, 'event-edit-voting-cutoff-time', timeValue(newCutoffDate));
    typeInto(harness, 'event-edit-voting-option-0', 'In');
    typeInto(harness, 'event-edit-voting-option-1', 'Out');
    click(harness, 'event-edit-voting-add-option');
    typeInto(harness, 'event-edit-voting-option-2', 'Maybe');
    click(harness, 'event-edit-voting-resolution-manual');
    setChecked(harness, 'event-edit-voting-members-can-add', false);
    save(harness);

    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request).toEqual({
      title: 'Games night 2',
      description: 'New description',
      location: 'New place',
      allDay: false,
      startTime: '19:30',
      endTime: '22:00',
      votingConfig: {
        votingCutoff: newCutoffDate.toISOString(),
        responseOptions: ['In', 'Out', 'Maybe'],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false,
        consensusRule: 'MOST_VOTES',
        earlyEndEnabled: true,
        tieBreak: 'EARLIEST'
      }
    });
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('rejects a blank or overlong title before saving', async () => {
    const harness = await render(of(event({votingConfig: votingConfig()})));

    typeInto(harness, 'event-edit-title', '   ');
    save(harness);
    expect(byTestId(harness, 'event-edit-title-error')?.textContent)
      .toContain('A title is required.');
    expect(eventsService.update).not.toHaveBeenCalled();

    typeInto(harness, 'event-edit-title', 'A'.repeat(201));
    expect(byTestId(harness, 'event-edit-title-error')?.textContent)
      .toContain('The title must be 200 characters or fewer.');
    save(harness);
    expect(eventsService.update).not.toHaveBeenCalled();
  });

  it('rejects overlong description and location before saving', async () => {
    const harness = await render(of(event({votingConfig: votingConfig()})));

    typeInto(harness, 'event-edit-description', 'D'.repeat(2001));
    typeInto(harness, 'event-edit-location', 'L'.repeat(201));
    save(harness);

    expect(byTestId(harness, 'event-edit-description-error')?.textContent)
      .toContain('The description must be 2000 characters or fewer.');
    expect(byTestId(harness, 'event-edit-location-error')?.textContent)
      .toContain('The location must be 200 characters or fewer.');
    expect(eventsService.update).not.toHaveBeenCalled();
  });

  it('rejects invalid response options before saving', async () => {
    const harness = await render(of(event({votingConfig: votingConfig()})));

    typeInto(harness, 'event-edit-voting-option-0', 'Yes');
    typeInto(harness, 'event-edit-voting-option-1', 'yes');
    save(harness);
    expect(byTestId(harness, 'event-edit-voting-options-error')?.textContent)
      .toContain('Response options must be unique ignoring case.');
    expect(eventsService.update).not.toHaveBeenCalled();

    typeInto(harness, 'event-edit-voting-option-1', '   ');
    save(harness);
    expect(byTestId(harness, 'event-edit-voting-option-error-1')?.textContent)
      .toContain('Response options cannot be blank.');
    expect(eventsService.update).not.toHaveBeenCalled();

    typeInto(harness, 'event-edit-voting-option-1', 'A'.repeat(41));
    save(harness);
    expect(byTestId(harness, 'event-edit-voting-option-error-1')?.textContent)
      .toContain('Each response option must be 40 characters or fewer.');
    expect(eventsService.update).not.toHaveBeenCalled();

    typeInto(harness, 'event-edit-voting-option-1', 'No');
    click(harness, 'event-edit-voting-remove-option-1');
    save(harness);
    expect(byTestId(harness, 'event-edit-voting-options-error')?.textContent)
      .toContain('Choose between 2 and 6 response options.');
    expect(eventsService.update).not.toHaveBeenCalled();

    for (let i = 0; i < 6; i++) {
      click(harness, 'event-edit-voting-add-option');
    }
    save(harness);
    expect(byTestId(harness, 'event-edit-voting-options-error')?.textContent)
      .toContain('Choose between 2 and 6 response options.');
    expect(eventsService.update).not.toHaveBeenCalled();
  });

  it('rejects a past changed voting cutoff and invalid time ranges', async () => {
    const harness = await render(of(event({
      allDay: false,
      startTime: '19:00:00',
      endTime: '21:00:00',
      votingConfig: votingConfig({votingCutoff: futureDate(4).toISOString()})
    })));

    const past = pastDate();
    typeInto(harness, 'event-edit-voting-cutoff', dateValue(past));
    typeInto(harness, 'event-edit-voting-cutoff-time', timeValue(past));
    save(harness);
    expect(byTestId(harness, 'event-edit-voting-cutoff-error')?.textContent)
      .toContain('The voting cutoff must be in the future.');
    expect(eventsService.update).not.toHaveBeenCalled();

    typeInto(harness, 'event-edit-voting-cutoff', dateValue(futureDate(4)));
    typeInto(harness, 'event-edit-voting-cutoff-time', timeValue(futureDate(4)));
    typeInto(harness, 'event-edit-start', '');
    save(harness);
    expect(byTestId(harness, 'event-edit-start-error')?.textContent)
      .toContain('A start time is required.');
    expect(eventsService.update).not.toHaveBeenCalled();

    typeInto(harness, 'event-edit-start', '22:00');
    typeInto(harness, 'event-edit-end', '21:00');
    save(harness);
    expect(byTestId(harness, 'event-edit-end-error')?.textContent)
      .toContain('The end time must be after the start time.');
    expect(eventsService.update).not.toHaveBeenCalled();
  });

  it('allows an unchanged past cutoff and sends the original cutoff exactly', async () => {
    const originalCutoff = pastDate().toISOString();
    const harness = await render(of(event({
      votingConfig: votingConfig({votingCutoff: originalCutoff})
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    typeInto(harness, 'event-edit-title', 'Games night 2');
    save(harness);

    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.votingConfig?.votingCutoff).toBe(originalCutoff);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('shows a vote-reset warning and requires confirmation before erasing votes', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig({responseOptions: ['In', 'Out']}),
      dates: [
        {
          id: 21,
          date: '2027-01-10',
          addedByName: 'Alice',
          votes: [
            {memberId: 1, memberName: 'Alice', optionId: 101},
            {memberId: 2, memberName: 'Bob', optionId: 101}
          ]
        },
        {
          id: 22,
          date: '2027-01-11',
          addedByName: 'Alice',
          votes: [{memberId: 3, memberName: 'Carol', optionId: 102}]
        }
      ]
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    eventsService.update.and.returnValue(of(event({status: 'PROPOSED'})));

    typeInto(harness, 'event-edit-voting-option-0', 'Alpha');

    const warning = byTestId(harness, 'event-edit-vote-reset-warning')?.textContent ?? '';
    expect(warning).toContain(
      'Changing response options will erase all 3 votes. Members will have to vote again.');
    expect(eventsService.update).not.toHaveBeenCalled();

    save(harness);
    expect(eventsService.update).not.toHaveBeenCalled();
    const dialog = byTestId(harness, 'event-edit-vote-reset-dialog');
    expect(dialog).not.toBeNull();
    expect(byTestId(harness, 'event-edit-vote-reset-message')?.textContent)
      .toContain('Changing response options will erase all 3 votes. Members will have to vote again.');
    expect(byTestId(harness, 'event-edit-vote-reset-confirm')?.textContent?.trim())
      .toBe('Erase 3 votes and save');

    click(harness, 'event-edit-vote-reset-dismiss');
    expect(byTestId(harness, 'event-edit-vote-reset-dialog')).toBeNull();
    expect(eventsService.update).not.toHaveBeenCalled();

    save(harness);
    click(harness, 'event-edit-vote-reset-confirm');

    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.votingConfig?.responseOptions).toEqual(['Alpha', 'Out']);
    expect(request.acknowledgeVoteReset).toBe(true);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('shows no warning and sends no acknowledgement for a title-only edit', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig(),
      dates: [{id: 21, date: '2027-01-10', addedByName: 'Alice', votes: [
        {memberId: 1, memberName: 'Alice', optionId: 101}
      ]}]
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    typeInto(harness, 'event-edit-title', 'Games night 2');

    expect(byTestId(harness, 'event-edit-vote-reset-warning')).toBeNull();
    save(harness);

    expect(byTestId(harness, 'event-edit-vote-reset-dialog')).toBeNull();
    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.title).toBe('Games night 2');
    expect('acknowledgeVoteReset' in request).toBe(false);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('shows no warning when response options change on an event without votes', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig({responseOptions: ['In', 'Out']}),
      dates: [
        {id: 21, date: '2027-01-10', addedByName: 'Alice', votes: []},
        {id: 22, date: '2027-01-11', addedByName: 'Alice', votes: []}
      ]
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    typeInto(harness, 'event-edit-voting-option-0', 'Alpha');

    expect(byTestId(harness, 'event-edit-vote-reset-warning')).toBeNull();
    save(harness);

    expect(byTestId(harness, 'event-edit-vote-reset-dialog')).toBeNull();
    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.votingConfig?.responseOptions).toEqual(['Alpha', 'Out']);
    expect('acknowledgeVoteReset' in request).toBe(false);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('reopens the vote-reset dialog with the new count after a 409', async () => {
    const harness = await render(of(event({
      votingConfig: votingConfig({responseOptions: ['In', 'Out']}),
      dates: [{id: 21, date: '2027-01-10', addedByName: 'Alice', votes: [
        {memberId: 1, memberName: 'Alice', optionId: 101},
        {memberId: 2, memberName: 'Bob', optionId: 101}
      ]}]
    })));
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    eventsService.update.and.returnValues(
      throwError(() => new HttpErrorResponse({
        status: 409,
        error: {code: 'VOTE_RESET_REQUIRED', voteCount: 5}
      })),
      of(event({status: 'PROPOSED'}))
    );

    typeInto(harness, 'event-edit-voting-option-0', 'Alpha');
    save(harness);
    expect(byTestId(harness, 'event-edit-vote-reset-confirm')?.textContent?.trim())
      .toBe('Erase 2 votes and save');

    click(harness, 'event-edit-vote-reset-confirm');

    expect(eventsService.update).toHaveBeenCalledTimes(1);
    expect(byTestId(harness, 'event-edit-vote-reset-dialog')).not.toBeNull();
    expect(byTestId(harness, 'event-edit-vote-reset-message')?.textContent)
      .toContain('Changing response options will erase all 5 votes. Members will have to vote again.');
    expect(byTestId(harness, 'event-edit-vote-reset-confirm')?.textContent?.trim())
      .toBe('Erase 5 votes and save');
    expect(byTestId(harness, 'event-edit-vote-reset-warning')?.textContent)
      .toContain('Changing response options will erase all 5 votes.');

    click(harness, 'event-edit-vote-reset-confirm');

    expect(eventsService.update).toHaveBeenCalledTimes(2);
    expect(eventsService.update.calls.mostRecent().args[2].acknowledgeVoteReset).toBe(true);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 12]);
  });

  it('shows a message instead of the form for a cancelled event', async () => {
    const harness = await render(of(event({status: 'CANCELLED'})));

    expect(byTestId(harness, 'event-edit-cancelled')).not.toBeNull();
    expect(byTestId(harness, 'event-edit-form')).toBeNull();
    expect(byTestId(harness, 'event-edit-cancelled-back')?.getAttribute('href'))
      .toBe('/page/7/events/12');
  });

  it('shows the not-found state for a 404', async () => {
    const harness = await render(throwError(() => new HttpErrorResponse({status: 404})));

    expect(byTestId(harness, 'event-edit-not-found')).not.toBeNull();
    expect(byTestId(harness, 'event-edit-form')).toBeNull();
  });

  it('prefills the voting cutoff in the member timezone and saves the entered instant', async () => {
    const cutoffInstant = new Date(Date.now() + 3 * 24 * 60 * 60 * 1000);
    const harness = await render(of(event({
      allDay: false,
      startTime: '19:00:00',
      endTime: '21:00:00',
      votingConfig: votingConfig({votingCutoff: cutoffInstant.toISOString()})
    })), 'Asia/Tokyo');
    const expectedDate = dateValueInZone(cutoffInstant, 'Asia/Tokyo');
    const expectedTime = timeValueInZone(cutoffInstant, 'Asia/Tokyo');

    expect(inputValue(harness, 'event-edit-voting-cutoff')).toBe(expectedDate);
    expect(inputValue(harness, 'event-edit-voting-cutoff-time')).toBe(expectedTime);

    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    typeInto(harness, 'event-edit-voting-cutoff-time', '18:00');
    save(harness);

    expect(eventsService.update).toHaveBeenCalledTimes(1);
    const request = eventsService.update.calls.mostRecent().args[2] as UpdateEventRequest;
    expect(request.votingConfig?.votingCutoff)
      .toBe(new Date(`${expectedDate}T18:00:00+09:00`).toISOString());
  });

  it('validates a changed voting cutoff against the member timezone', async () => {
    const harness = await render(of(event({
      allDay: false,
      startTime: '19:00:00',
      endTime: '21:00:00',
      votingConfig: votingConfig({votingCutoff: new Date(Date.now() + 4 * 24 * 60 * 60 * 1000).toISOString()})
    })), 'Asia/Tokyo');
    const past = new Date(Date.now() - 30 * 60 * 1000);

    typeInto(harness, 'event-edit-voting-cutoff', dateValueInZone(past, 'Asia/Tokyo'));
    typeInto(harness, 'event-edit-voting-cutoff-time', timeValueInZone(past, 'Asia/Tokyo'));
    save(harness);

    expect(eventsService.update).not.toHaveBeenCalled();
    expect(byTestId(harness, 'event-edit-voting-cutoff-error')?.textContent)
      .toContain('The voting cutoff must be in the future.');
  });
});
