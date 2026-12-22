import {ComponentFixture, TestBed, fakeAsync, tick} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {HttpErrorResponse} from '@angular/common/http';
import {ReactiveFormsModule} from '@angular/forms';
import {Router} from '@angular/router';
import {RouterTestingModule} from '@angular/router/testing';
import {of, Subject, throwError} from 'rxjs';
import {EventCreateComponent} from './event-create.component';
import {DateAvailabilityComponent} from '../date-availability/date-availability.component';
import {InfoTooltipComponent} from '../info-tooltip/info-tooltip.component';
import {EventsService} from '../../../services/events.service';
import {AvailabilityService} from '../../../services/availability.service';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {browserTimeZone} from '../../../utilities/timezones';
import {dateValueInZone, timeValueInZone} from '../../../utilities/event-time';
import {AvailabilitySummary} from '../../../models/availability/availability.models';
import {CreateEventRequest, EventSummary} from '../../../models/events/event.models';

describe('EventCreateComponent', () => {
  let fixture: ComponentFixture<EventCreateComponent>;
  let eventsService: jasmine.SpyObj<EventsService>;
  let availabilityService: jasmine.SpyObj<AvailabilityService>;
  let router: Router;

  const event = (overrides: Partial<EventSummary> = {}): EventSummary => ({
    id: 42,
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

  function dateInDays(days: number): string {
    const date = new Date();
    date.setDate(date.getDate() + days);
    const pad = (value: number): string => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
  }

  function emptySummary(): AvailabilitySummary {
    return {from: '', to: '', members: []};
  }

  function configure(memberZone: string = browserTimeZone()): void {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['create']);
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    availabilityService.summary.and.returnValue(of(emptySummary()));

    TestBed.configureTestingModule({
      declarations: [EventCreateComponent, DateAvailabilityComponent, InfoTooltipComponent],
      imports: [CommonModule, ReactiveFormsModule, RouterTestingModule.withRoutes([])],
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
            activeMember$: of({id: 5, groupId: 7, displayName: 'Alice', timeZone: memberZone}),
            currentMember: () => ({id: 5, groupId: 7, displayName: 'Alice', timeZone: memberZone})
          }
        }
      ]
    });

    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);

    fixture = TestBed.createComponent(EventCreateComponent);
    fixture.detectChanges();
  }

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  function allByTestId(testId: string): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll(`[data-testid="${testId}"]`));
  }

  function typeInto(testId: string, value: string): void {
    const field = byTestId(testId) as HTMLInputElement | HTMLTextAreaElement;
    field.value = value;
    field.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(): void {
    (byTestId('event-create-submit') as HTMLButtonElement).click();
    fixture.detectChanges();
  }

  function setAllDay(checked: boolean): void {
    setChecked('event-create-all-day', checked);
  }

  function setChecked(testId: string, checked: boolean): void {
    const checkbox = byTestId(testId) as HTMLInputElement;
    checkbox.checked = checked;
    checkbox.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function setSelectValue(testId: string, value: string): void {
    const select = byTestId(testId) as HTMLSelectElement;
    select.value = value;
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function click(testId: string): void {
    (byTestId(testId) as HTMLElement).click();
    fixture.detectChanges();
  }

  function enterDate(index: number, value: string): void {
    if (!byTestId(`event-create-date-${index}`)) {
      click('event-create-add-date');
    }
    typeInto(`event-create-date-${index}`, value);
  }

  function pickDates(...dates: string[]): void {
    dates.forEach((date, index) => enterDate(index, date));
  }

  function optionInputs(): HTMLInputElement[] {
    return Array.from(
      fixture.nativeElement.querySelectorAll('input[data-testid^="event-create-voting-option-"]')
    ) as HTMLInputElement[];
  }

  function futureCutoffDate(): string {
    return dateInDays(1);
  }

  function endOfDayIso(date: string): string {
    const [year, month, day] = date.split('-').map(Number);
    return new Date(year, month - 1, day, 23, 59, 59, 999).toISOString();
  }

  function dateTimeIso(date: string, time: string): string {
    const [year, month, day] = date.split('-').map(Number);
    const [hours, minutes] = time.split(':').map(Number);
    return new Date(year, month - 1, day, hours, minutes, 0, 0).toISOString();
  }

  it('adds an information button to every event-create field', () => {
    configure();
    pickDates(dateInDays(5), dateInDays(6));
    setAllDay(false);

    const fields: Array<{testId: string; fieldName: string}> = [
      {testId: 'event-create-title-info', fieldName: 'Title'},
      {testId: 'event-create-description-info', fieldName: 'Description'},
      {testId: 'event-create-location-info', fieldName: 'Location'},
      {testId: 'event-create-dates-info', fieldName: 'Date options'},
      {testId: 'event-create-all-day-info', fieldName: 'All day'},
      {testId: 'event-create-start-info', fieldName: 'Starts'},
      {testId: 'event-create-end-info', fieldName: 'Ends'},
      {testId: 'event-create-default-date-info', fieldName: 'Preferred date'},
      {testId: 'event-create-voting-cutoff-info', fieldName: 'Voting cutoff date'},
      {testId: 'event-create-voting-options-info', fieldName: 'Response options'},
      {testId: 'event-create-voting-resolution-info', fieldName: 'Resolution'},
      {testId: 'event-create-voting-resolution-consensus-info', fieldName: 'Consensus rule'},
      {testId: 'event-create-voting-resolution-early-end-info', fieldName: 'Early end'},
      {testId: 'event-create-voting-resolution-tie-break-info', fieldName: 'Tie-break'},
      {testId: 'event-create-voting-members-can-add-info', fieldName: 'Members can add dates'}
    ];

    fields.forEach(({testId, fieldName}) => {
      const trigger = byTestId(testId);
      expect(trigger).withContext(fieldName).not.toBeNull();
      expect(trigger?.getAttribute('aria-label')).toBe(`More information about ${fieldName}`);
    });
  });

  it('reveals field explanations on hover and keeps them hidden until invoked', () => {
    configure();
    const trigger = byTestId('event-create-description-info') as HTMLButtonElement;
    const wrapper = trigger.parentElement as HTMLElement;

    expect(byTestId('event-create-description-info-tooltip')).toBeNull();

    wrapper.dispatchEvent(new MouseEvent('mouseenter'));
    fixture.detectChanges();
    expect(byTestId('event-create-description-info-tooltip')?.textContent)
      .toContain('Tell the group about what this event is for and what you\'ll do');
    expect(trigger.getAttribute('aria-expanded')).toBe('true');

    wrapper.dispatchEvent(new MouseEvent('mouseleave'));
    fixture.detectChanges();
    expect(byTestId('event-create-description-info-tooltip')).toBeNull();
  });

  it('shows the location and dates explanations when the information buttons are clicked', () => {
    configure();
    pickDates(dateInDays(5), dateInDays(6));

    const examples: Array<{testId: string; expected: string}> = [
      {
        testId: 'event-create-location-info',
        expected: 'A name or address for where the event will happen'
      },
      {
        testId: 'event-create-dates-info',
        expected: 'Enter options for when you think this event could be'
      }
    ];

    examples.forEach(({testId, expected}) => {
      const trigger = byTestId(testId) as HTMLButtonElement;
      trigger.click();
      fixture.detectChanges();
      expect(byTestId(`${testId}-tooltip`)?.textContent).toContain(expected);
      trigger.click();
      fixture.detectChanges();
      expect(byTestId(`${testId}-tooltip`)).toBeNull();
    });
  });

  it('blocks submit and shows an error when the title is empty', () => {
    configure();

    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-title-error')?.textContent).toContain('A title is required');
  });

  it('trims the title and description, creates the event and opens its details', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', '  Games night  ');
    typeInto('event-create-description', '  Bring snacks  ');
    typeInto('event-create-location', '  The Blue Door  ');
    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: 'Bring snacks',
      location: 'The Blue Door',
      allDay: true,
      startTime: null,
      endTime: null
    });
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 42]);
  });

  it('sends location and all-day by default for a title-only event', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null
    });
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events', 42]);
  });

  it('blocks submit and shows an error for a candidate date in the past', () => {
    configure();

    typeInto('event-create-title', 'Games night');
    enterDate(0, dateInDays(-1));
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-date-error-0')?.textContent)
      .toContain('Candidate dates must be today or later');
  });

  it('blocks submit and shows an error for a candidate date too far ahead', () => {
    configure();

    typeInto('event-create-title', 'Games night');
    enterDate(0, dateInDays(366));
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-date-error-0')?.textContent)
      .toContain('Candidate dates must be within 365 days');
  });

  it('blocks submit and shows an error for duplicate candidate dates', () => {
    configure();
    const date = dateInDays(5);

    typeInto('event-create-title', 'Games night');
    pickDates(date, date);
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-dates-error')?.textContent)
      .toContain('Candidate dates must be unique');
  });

  it('blocks submit and shows an error for more than 20 candidate dates', () => {
    configure();
    typeInto('event-create-title', 'Games night');
    for (let i = 0; i < 20; i++) {
      click('event-create-add-date');
    }
    for (let i = 0; i < 21; i++) {
      typeInto(`event-create-date-${i}`, dateInDays(i + 1));
    }
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-dates-error')?.textContent)
      .toContain('An event may have at most 20 candidate dates');
  });

  it('shows no all-day or time controls with no dates and places them with dates once chosen', () => {
    configure();
    const date = dateInDays(5);

    expect(byTestId('event-create-all-day')).toBeNull();
    expect(byTestId('event-create-start')).toBeNull();
    expect(byTestId('event-create-end')).toBeNull();
    expect(byTestId('event-create-dates-section')).not.toBeNull();

    enterDate(0, date);

    const section = byTestId('event-create-dates-section') as HTMLElement;
    expect(section.contains(byTestId('event-create-all-day'))).toBeTrue();
    expect(byTestId('event-create-start')).toBeNull();
    expect(byTestId('event-create-end')).toBeNull();

    setAllDay(false);

    expect(section.contains(byTestId('event-create-start'))).toBeTrue();
    expect(section.contains(byTestId('event-create-end'))).toBeTrue();
  });

  it('shows start and end inputs only when all-day is switched off', () => {
    configure();
    pickDates(dateInDays(5));

    expect(byTestId('event-create-start')).toBeNull();
    expect(byTestId('event-create-end')).toBeNull();

    setAllDay(false);

    expect(byTestId('event-create-start')).not.toBeNull();
    expect(byTestId('event-create-end')).not.toBeNull();

    setAllDay(true);

    expect(byTestId('event-create-start')).toBeNull();
    expect(byTestId('event-create-end')).toBeNull();
  });

  it('requires a start time when not all-day', () => {
    configure();

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5));
    setAllDay(false);
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-start-error')?.textContent).toContain('A start time is required');
  });

  it('rejects an end time that is not after the start time', () => {
    configure();

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5));
    setAllDay(false);
    typeInto('event-create-start', '20:00');
    typeInto('event-create-end', '19:00');
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-end-error')?.textContent).toContain('The end time must be after the start time');
  });

  it('sends the selected date and start and end times when the event is not all-day', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42, allDay: false})));
    const date = dateInDays(5);

    typeInto('event-create-title', 'Games night');
    pickDates(date);
    setAllDay(false);
    typeInto('event-create-start', '19:30');
    typeInto('event-create-end', '22:00');
    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: false,
      startTime: '19:30',
      endTime: '22:00',
      dates: [date]
    });
  });

  it('clears and disables the time inputs when all-day is switched back on', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const date = dateInDays(5);

    typeInto('event-create-title', 'Games night');
    pickDates(date);
    setAllDay(false);
    typeInto('event-create-start', '19:30');
    typeInto('event-create-end', '22:00');
    setAllDay(true);
    submit();

    expect(byTestId('event-create-start')).toBeNull();
    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null,
      dates: [date]
    });
  });

  it('shows an error for a location over 200 characters', () => {
    configure();

    typeInto('event-create-title', 'Games night');
    typeInto('event-create-location', 'L'.repeat(201));
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-location-error')?.textContent).toContain('200 characters or fewer');
  });

  it('keeps the entered values and shows an error when creation fails', () => {
    configure();
    eventsService.create.and.returnValue(throwError(() => new HttpErrorResponse({status: 500})));

    typeInto('event-create-title', 'Games night');
    typeInto('event-create-description', 'Bring snacks');
    submit();

    expect(byTestId('event-create-error')).not.toBeNull();
    expect((byTestId('event-create-title') as HTMLInputElement).value).toBe('Games night');
    expect((byTestId('event-create-description') as HTMLTextAreaElement).value).toBe('Bring snacks');
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('shows availability for the chosen dates and requests the range once for several dates', fakeAsync(() => {
    configure('Asia/Tokyo');
    const first = dateInDays(5);
    const second = dateInDays(6);
    const summary: AvailabilitySummary = {
      from: first,
      to: second,
      members: [
        {
          memberId: 1,
          displayName: 'Alice',
          days: [
            {date: first, status: 'FREE', windows: []},
            {date: second, status: 'BUSY', windows: []}
          ]
        },
        {
          memberId: 2,
          displayName: 'Bob',
          days: [
            {date: first, status: 'NONE', windows: []},
            {date: second, status: 'PARTIAL', windows: []}
          ]
        }
      ]
    };
    availabilityService.summary.and.returnValue(of(summary));

    enterDate(0, first);
    tick(300);
    fixture.detectChanges();

    expect(availabilityService.summary).toHaveBeenCalledWith('MyGroup', first, first, 'Asia/Tokyo');
    expect(allByTestId('date-availability').length).toBe(1);

    enterDate(1, second);
    tick(300);
    fixture.detectChanges();

    expect(availabilityService.summary).toHaveBeenCalledWith('MyGroup', first, second, 'Asia/Tokyo');
    const blocks = allByTestId('date-availability');
    expect(blocks.length).toBe(2);
    expect(blocks[0].textContent).toContain('Alice');
    expect(blocks[0].textContent).toContain('free');
    expect(blocks[1].textContent).toContain('Bob');
    expect(blocks[1].textContent).toContain('partly');
  }));

  it('does not request availability for invalid partial dates while typing', fakeAsync(() => {
    configure();
    availabilityService.summary.and.returnValue(of(emptySummary()));
    const later = dateInDays(20);

    typeInto('event-create-date-0', '0002-01-23');
    tick(300);
    fixture.detectChanges();
    expect(availabilityService.summary).not.toHaveBeenCalled();

    typeInto('event-create-date-0', dateInDays(10));
    typeInto('event-create-date-0', later);
    tick(299);
    fixture.detectChanges();
    expect(availabilityService.summary).not.toHaveBeenCalled();

    tick(1);
    fixture.detectChanges();
    expect(availabilityService.summary).toHaveBeenCalledTimes(1);
    expect(availabilityService.summary).toHaveBeenCalledWith('MyGroup', later, later, browserTimeZone());
  }));

  it('shows the voting section only with two or more dates and a note for a single date', () => {
    configure();
    const first = dateInDays(5);
    const second = dateInDays(6);

    expect(byTestId('event-create-voting-section')).toBeNull();
    expect(byTestId('event-create-single-date-note')).toBeNull();

    enterDate(0, first);

    expect(byTestId('event-create-voting-section')).toBeNull();
    expect(byTestId('event-create-single-date-note')?.textContent)
      .toContain('scheduled immediately');

    enterDate(1, second);

    expect(byTestId('event-create-voting-section')).not.toBeNull();
    expect(byTestId('event-create-single-date-note')).toBeNull();

    click('event-create-remove-date-1');

    expect(byTestId('event-create-voting-section')).toBeNull();
    expect(byTestId('event-create-single-date-note')).not.toBeNull();
  });

  it('has no standalone voting checkbox', () => {
    configure();

    expect(byTestId('event-create-voting-enabled')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Let members vote on several dates');

    pickDates(dateInDays(5), dateInDays(6));

    expect(byTestId('event-create-voting-enabled')).toBeNull();
  });

  it('shows default resolution settings selected in the advanced section', () => {
    configure();
    pickDates(dateInDays(5), dateInDays(6));
    click('event-create-voting-advanced-rules-toggle');

    const advanced = byTestId('event-create-voting-advanced-rules');
    expect(advanced?.textContent).toContain('Advanced resolution rules');
    expect((byTestId('event-create-voting-resolution-consensus-most-votes') as HTMLInputElement).checked)
      .toBeTrue();
    expect((byTestId('event-create-voting-resolution-consensus-all-yes') as HTMLInputElement).checked)
      .toBeFalse();
    expect((byTestId('event-create-voting-resolution-early-end') as HTMLInputElement).checked)
      .toBeTrue();
    expect((byTestId('event-create-voting-resolution-tie-break-earliest') as HTMLInputElement).checked)
      .toBeTrue();
    expect((byTestId('event-create-voting-resolution-tie-break-latest') as HTMLInputElement).checked)
      .toBeFalse();
  });

  it('submits chosen consensus rule, early end and tie-break', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffInput = futureCutoffDate();

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', cutoffInput);
    click('event-create-voting-advanced-rules-toggle');
    click('event-create-voting-resolution-consensus-all-yes');
    setChecked('event-create-voting-resolution-early-end', false);
    click('event-create-voting-resolution-tie-break-latest');
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.consensusRule).toBe('ALL_YES');
    expect(request.votingConfig?.earlyEndEnabled).toBeFalse();
    expect(request.votingConfig?.tieBreak).toBe('LATEST');
  });

  it('disables the early-end toggle with a hint in manual mode', () => {
    configure();
    pickDates(dateInDays(5), dateInDays(6));
    click('event-create-voting-resolution-manual');

    expect((byTestId('event-create-voting-resolution-early-end') as HTMLInputElement).disabled)
      .toBeTrue();
    expect(byTestId('event-create-voting-resolution-early-end-hint')?.textContent)
      .toContain('Early end only applies to automatic resolution.');

    click('event-create-voting-resolution-automatic');
    expect((byTestId('event-create-voting-resolution-early-end') as HTMLInputElement).disabled)
      .toBeFalse();
    expect(byTestId('event-create-voting-resolution-early-end-hint')).toBeNull();
  });

  it('shows the voting settings with defaults when two or more dates are selected', () => {
    configure();
    const first = dateInDays(6);
    const second = dateInDays(5);

    pickDates(first, second);

    expect(byTestId('event-create-voting-cutoff')).not.toBeNull();
    expect(byTestId('event-create-voting-cutoff-time')).not.toBeNull();
    const options = optionInputs();
    expect(options.length).toBe(2);
    expect(options[0].value).toBe('Yes');
    expect(options[1].value).toBe('No');
    expect((byTestId('event-create-voting-resolution-automatic') as HTMLInputElement).checked).toBeTrue();
    expect((byTestId('event-create-voting-resolution-manual') as HTMLInputElement).checked).toBeFalse();
    expect((byTestId('event-create-voting-members-can-add') as HTMLInputElement).checked).toBeTrue();
  });

  it('shows the preferred date only when voting is configured and defaults to the earliest date', () => {
    configure();
    const later = dateInDays(6);
    const earlier = dateInDays(5);

    expect(byTestId('event-create-default-date')).toBeNull();

    enterDate(0, later);
    expect(byTestId('event-create-default-date')).toBeNull();

    enterDate(1, earlier);
    const select = byTestId('event-create-default-date') as HTMLSelectElement;
    expect(select).not.toBeNull();
    expect(select.value).toBe(earlier);
    const optionValues = Array.from(select.options).map(option => option.value);
    expect(optionValues).toEqual([earlier, later]);

    setSelectValue('event-create-default-date', later);
    expect((byTestId('event-create-default-date') as HTMLSelectElement).value).toBe(later);

    click('event-create-remove-date-1');
    expect(byTestId('event-create-default-date')).toBeNull();
  });

  it('submits a single date without votingConfig and shows no voting settings', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const date = dateInDays(5);

    typeInto('event-create-title', 'Games night');
    pickDates(date);
    expect(byTestId('event-create-voting-section')).toBeNull();
    expect(byTestId('event-create-single-date-note')).not.toBeNull();
    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null,
      dates: [date]
    });
  });

  it('labels dates as date options and explains that one date skips voting', () => {
    configure();

    const datesSection = byTestId('event-create-dates-section')?.textContent ?? '';
    expect(datesSection).toContain('Date options');
    expect(datesSection)
      .toContain('Add one date option to schedule immediately without voting, or two or more to let members vote.');

    enterDate(0, dateInDays(5));

    expect(byTestId('event-create-single-date-note')?.textContent).toContain('voting is skipped');
    expect(byTestId('event-create-single-date-note')?.textContent).toContain('scheduled immediately');

    enterDate(1, dateInDays(6));

    expect(byTestId('event-create-dates-section')?.textContent).toContain('Preferred date');
  });

  it('blocks submit and shows an error when several dates have no cutoff', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-cutoff-error')?.textContent)
      .toContain('A voting cutoff is required');
  });

  it('rejects a voting cutoff in the past', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', dateInDays(-1));
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-cutoff-error')?.textContent)
      .toContain('The voting cutoff must be in the future');
  });

  it('sends several dates with the earliest defaultDate and voting defaults', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const first = dateInDays(5);
    const second = dateInDays(6);
    const cutoffInput = futureCutoffDate();

    typeInto('event-create-title', 'Games night');
    pickDates(first, second);
    typeInto('event-create-voting-cutoff', cutoffInput);
    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null,
      dates: [first, second],
      defaultDate: first,
      votingConfig: {
        votingCutoff: endOfDayIso(cutoffInput),
        responseOptions: ['Yes', 'No'],
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true,
        consensusRule: 'MOST_VOTES',
        earlyEndEnabled: true,
        tieBreak: 'EARLIEST'
      }
    });
  });

  it('uses the optional cutoff time when provided', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffDate = dateInDays(2);
    const cutoffTime = '18:35';

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', cutoffDate);
    typeInto('event-create-voting-cutoff-time', cutoffTime);
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.votingCutoff).toBe(dateTimeIso(cutoffDate, cutoffTime));
  });

  it('sends the chosen preferred date when several dates are submitted', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const first = dateInDays(5);
    const second = dateInDays(6);

    typeInto('event-create-title', 'Games night');
    pickDates(first, second);
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    setSelectValue('event-create-default-date', second);
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.dates).toEqual([first, second]);
    expect(request.defaultDate).toBe(second);
    expect(request.votingConfig?.responseOptions).toEqual(['Yes', 'No']);
  });

  it('sends Manual resolution when selected', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffInput = futureCutoffDate();

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', cutoffInput);
    click('event-create-voting-resolution-manual');
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.resolutionMode).toBe('MANUAL');
  });

  it('sends membersCanAddDates false when unchecked', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffInput = futureCutoffDate();

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', cutoffInput);
    setChecked('event-create-voting-members-can-add', false);
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.membersCanAddDates).toBeFalse();
  });

  it('trims response options before sending', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    typeInto('event-create-voting-option-0', '  Yes  ');
    typeInto('event-create-voting-option-1', '  No  ');
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.responseOptions).toEqual(['Yes', 'No']);
  });

  it('rejects case-insensitive duplicate response options', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    typeInto('event-create-voting-option-1', ' yes ');
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-options-error')?.textContent)
      .toContain('unique ignoring case');
  });

  it('rejects blank response options', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    typeInto('event-create-voting-option-1', '   ');
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-option-error-1')?.textContent)
      .toContain('cannot be blank');
  });

  it('rejects fewer than 2 response options', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    click('event-create-voting-remove-option-1');
    submit();

    expect(optionInputs().length).toBe(1);
    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-options-error')?.textContent)
      .toContain('between 2 and 6');
  });

  it('rejects more than 6 response options', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    for (let i = 0; i < 5; i++) {
      click('event-create-voting-add-option');
    }
    expect(optionInputs().length).toBe(7);
    for (let i = 0; i < 7; i++) {
      typeInto(`event-create-voting-option-${i}`, `Option ${i + 1}`);
    }
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-options-error')?.textContent)
      .toContain('between 2 and 6');
  });

  it('drops votingConfig and defaultDate when the dates drop to one', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const first = dateInDays(5);

    typeInto('event-create-title', 'Games night');
    pickDates(first, dateInDays(6));
    typeInto('event-create-voting-cutoff', futureCutoffDate());
    click('event-create-remove-date-1');

    expect(byTestId('event-create-voting-cutoff')).toBeNull();
    expect(byTestId('event-create-default-date')).toBeNull();

    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null,
      dates: [first]
    });
  });

  it('disables the submit button while the request is in flight', () => {
    configure();
    const response = new Subject<EventSummary>();
    eventsService.create.and.returnValue(response.asObservable());

    typeInto('event-create-title', 'Games night');
    submit();

    const button = byTestId('event-create-submit') as HTMLButtonElement;
    expect(button.disabled).toBeTrue();

    response.next(event());
    response.complete();
    fixture.detectChanges();

    expect(button.disabled).toBeFalse();
  });

  it('interprets the voting cutoff in the member timezone', () => {
    configure('Asia/Tokyo');
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffDate = dateInDays(3);

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    typeInto('event-create-voting-cutoff', cutoffDate);
    typeInto('event-create-voting-cutoff-time', '18:00');
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.votingCutoff)
      .toBe(new Date(`${cutoffDate}T18:00:00+09:00`).toISOString());
  });

  it('validates the voting cutoff against the member timezone', () => {
    configure('Asia/Tokyo');
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    pickDates(dateInDays(5), dateInDays(6));
    const past = new Date(Date.now() - 30 * 60 * 1000);
    typeInto('event-create-voting-cutoff', dateValueInZone(past, 'Asia/Tokyo'));
    typeInto('event-create-voting-cutoff-time', timeValueInZone(past, 'Asia/Tokyo'));
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-cutoff-error')?.textContent)
      .toContain('The voting cutoff must be in the future');

    const upcoming = new Date(Date.now() + 30 * 60 * 1000);
    typeInto('event-create-voting-cutoff', dateValueInZone(upcoming, 'Asia/Tokyo'));
    typeInto('event-create-voting-cutoff-time', timeValueInZone(upcoming, 'Asia/Tokyo'));
    submit();

    expect(eventsService.create).toHaveBeenCalledTimes(1);
    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(new Date(request.votingConfig?.votingCutoff ?? '').getTime()).toBeGreaterThan(Date.now());
  });
});
