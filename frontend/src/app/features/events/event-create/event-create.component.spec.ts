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
import {EventSummary} from '../../../models/events/event.models';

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
    const checkbox = byTestId('event-create-all-day') as HTMLInputElement;
    checkbox.checked = checked;
    checkbox.dispatchEvent(new Event('change'));
    fixture.detectChanges();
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
