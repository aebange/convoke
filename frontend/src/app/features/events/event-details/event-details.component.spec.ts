import {Component} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {HttpErrorResponse} from '@angular/common/http';
import {RouterTestingHarness, RouterTestingModule} from '@angular/router/testing';
import {Observable, of, throwError} from 'rxjs';
import {EventDetailsComponent} from './event-details.component';
import {EventsService} from '../../../services/events.service';
import {AuthService} from '../../../services/auth.service';
import {EventSummary} from '../../../models/events/event.models';

@Component({template: ''})
class StubComponent {
}

describe('EventDetailsComponent', () => {
  let eventsService: jasmine.SpyObj<EventsService>;

  const event = (overrides: Partial<EventSummary> = {}): EventSummary => ({
    id: 12,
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

  async function render(
    result: Observable<EventSummary>,
    url = '/page/7/events/12'
  ): Promise<RouterTestingHarness> {
    eventsService = jasmine.createSpyObj<EventsService>('EventsService', ['get']);
    eventsService.get.and.returnValue(result);

    TestBed.configureTestingModule({
      declarations: [EventDetailsComponent, StubComponent],
      imports: [CommonModule, RouterTestingModule.withRoutes([
        {path: 'page/:groupId/events/:eventId', component: EventDetailsComponent},
        {path: '', component: StubComponent}
      ])],
      providers: [
        {provide: EventsService, useValue: eventsService},
        {
          provide: AuthService,
          useValue: {claims: () => ({groupName: 'MyGroup', groupId: 7})} as unknown as AuthService
        }
      ]
    });

    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    harness.detectChanges();
    return harness;
  }

  function byTestId(harness: RouterTestingHarness, testId: string): HTMLElement | null {
    return (harness.routeNativeElement as HTMLElement | null)
      ?.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  it('renders the title, description, creator, date and status badge', async () => {
    const harness = await render(of(event()));

    expect(byTestId(harness, 'event-details-title')?.textContent).toContain('Games night');
    expect(byTestId(harness, 'event-details-description')?.textContent).toContain('Bring snacks');
    expect(byTestId(harness, 'event-details-creator')?.textContent).toContain('Alice');
    expect(byTestId(harness, 'event-details-date')?.textContent).toContain('2026');
    expect(byTestId(harness, 'event-details-status')?.textContent).toContain('Proposed');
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

  it('links back to the events board', async () => {
    const harness = await render(of(event()));

    expect(byTestId(harness, 'event-details-back')?.getAttribute('href')).toBe('/page/7/events');
  });
});
