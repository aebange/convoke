import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {HttpErrorResponse} from '@angular/common/http';
import {ReactiveFormsModule} from '@angular/forms';
import {Router} from '@angular/router';
import {RouterTestingModule} from '@angular/router/testing';
import {of, Subject, throwError} from 'rxjs';
import {EventCreateComponent} from './event-create.component';
import {EventsService} from '../../../services/events.service';
import {AuthService} from '../../../services/auth.service';
import {CreateEventRequest, EventSummary} from '../../../models/events/event.models';

describe('EventCreateComponent', () => {
  let fixture: ComponentFixture<EventCreateComponent>;
  let eventsService: jasmine.SpyObj<EventsService>;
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
    createdById: 5,
    createdByName: 'Alice',
    createdAt: '2026-12-13T18:30:00',
    votingConfig: null,
    ...overrides
  });

  function configure(): void {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['create']);

    TestBed.configureTestingModule({
      declarations: [EventCreateComponent],
      imports: [CommonModule, ReactiveFormsModule, RouterTestingModule.withRoutes([])],
      providers: [
        {provide: EventsService, useValue: eventsService},
        {
          provide: AuthService,
          useValue: {claims: () => ({groupName: 'MyGroup', groupId: 7})} as unknown as AuthService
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

  function click(testId: string): void {
    (byTestId(testId) as HTMLElement).click();
    fixture.detectChanges();
  }

  function optionInputs(): HTMLInputElement[] {
    return Array.from(
      fixture.nativeElement.querySelectorAll('input[data-testid^="event-create-voting-option-"]')
    ) as HTMLInputElement[];
  }

  function localDateTimeInput(date: Date): string {
    const pad = (value: number): string => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
      + `T${pad(date.getHours())}:${pad(date.getMinutes())}`;
  }

  function futureCutoffInput(): string {
    return localDateTimeInput(new Date(Date.now() + 24 * 60 * 60 * 1000));
  }

  function pastCutoffInput(): string {
    return localDateTimeInput(new Date(Date.now() - 60 * 60 * 1000));
  }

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

  it('shows start and end inputs only when all-day is switched off', () => {
    configure();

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
    setAllDay(false);
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-start-error')?.textContent).toContain('A start time is required');
  });

  it('rejects an end time that is not after the start time', () => {
    configure();

    typeInto('event-create-title', 'Games night');
    setAllDay(false);
    typeInto('event-create-start', '20:00');
    typeInto('event-create-end', '19:00');
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-end-error')?.textContent).toContain('The end time must be after the start time');
  });

  it('sends the start and end times when the event is not all-day', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42, allDay: false})));

    typeInto('event-create-title', 'Games night');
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
      endTime: '22:00'
    });
  });

  it('clears and disables the time inputs when all-day is switched back on', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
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
      endTime: null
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

  it('hides voting settings by default and sends no votingConfig', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    expect(byTestId('event-create-voting-enabled')).not.toBeNull();
    expect(byTestId('event-create-voting-cutoff')).toBeNull();
    expect(byTestId('event-create-voting-options')).toBeNull();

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
  });

  it('shows voting settings with defaults when the toggle is on', () => {
    configure();

    expect(byTestId('event-create-voting-enabled')?.parentElement?.textContent)
      .toContain('Let members vote on several dates');

    setChecked('event-create-voting-enabled', true);

    expect(byTestId('event-create-voting-cutoff')).not.toBeNull();
    const options = optionInputs();
    expect(options.length).toBe(2);
    expect(options[0].value).toBe('Yes');
    expect(options[1].value).toBe('No');
    expect((byTestId('event-create-voting-resolution-automatic') as HTMLInputElement).checked).toBeTrue();
    expect((byTestId('event-create-voting-resolution-manual') as HTMLInputElement).checked).toBeFalse();
    expect((byTestId('event-create-voting-members-can-add') as HTMLInputElement).checked).toBeTrue();
  });

  it('blocks submit and shows an error when voting is on without a cutoff', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    setChecked('event-create-voting-enabled', true);
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-cutoff-error')?.textContent)
      .toContain('A voting cutoff is required');
  });

  it('rejects a voting cutoff in the past', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', pastCutoffInput());
    submit();

    expect(eventsService.create).not.toHaveBeenCalled();
    expect(byTestId('event-create-voting-cutoff-error')?.textContent)
      .toContain('The voting cutoff must be in the future');
  });

  it('sends voting defaults and the cutoff as an ISO instant', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffInput = futureCutoffInput();

    typeInto('event-create-title', 'Games night');
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', cutoffInput);
    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null,
      votingConfig: {
        votingCutoff: new Date(cutoffInput).toISOString(),
        responseOptions: ['Yes', 'No'],
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true
      }
    });
  });

  it('sends Manual resolution when selected', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffInput = futureCutoffInput();

    typeInto('event-create-title', 'Games night');
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', cutoffInput);
    click('event-create-voting-resolution-manual');
    submit();

    const request = eventsService.create.calls.mostRecent().args[1] as CreateEventRequest;
    expect(request.votingConfig?.resolutionMode).toBe('MANUAL');
  });

  it('sends membersCanAddDates false when unchecked', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));
    const cutoffInput = futureCutoffInput();

    typeInto('event-create-title', 'Games night');
    setChecked('event-create-voting-enabled', true);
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
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', futureCutoffInput());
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
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', futureCutoffInput());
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
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', futureCutoffInput());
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
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', futureCutoffInput());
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
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', futureCutoffInput());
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

  it('drops votingConfig when voting is toggled off again', () => {
    configure();
    eventsService.create.and.returnValue(of(event({id: 42})));

    typeInto('event-create-title', 'Games night');
    setChecked('event-create-voting-enabled', true);
    typeInto('event-create-voting-cutoff', futureCutoffInput());
    setChecked('event-create-voting-enabled', false);

    expect(byTestId('event-create-voting-cutoff')).toBeNull();

    submit();

    expect(eventsService.create).toHaveBeenCalledWith('MyGroup', {
      title: 'Games night',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null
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
});
