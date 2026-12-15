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
import {formatVotingCutoff} from '../../../utilities/event-time';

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
    votingConfig: null,
    dates: [],
    defaultDateId: null,
    confirmedDateId: null,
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

  it('shows the location and all-day', async () => {
    const harness = await render(of(event({location: 'The Blue Door', allDay: true})));

    expect(byTestId(harness, 'event-details-location')?.textContent).toContain('The Blue Door');
    expect(byTestId(harness, 'event-details-time')?.textContent).toContain('All day');
    expect(byTestId(harness, 'event-details-no-location')).toBeNull();
  });

  it('shows the start and end time range', async () => {
    const harness = await render(of(event({
      allDay: false,
      startTime: '19:30:00',
      endTime: '22:00:00'
    })));

    expect(byTestId(harness, 'event-details-time')?.textContent).toContain('19:30 – 22:00');
  });

  it('shows the start time only when there is no end time', async () => {
    const harness = await render(of(event({
      allDay: false,
      startTime: '19:30:00',
      endTime: null
    })));

    const time = byTestId(harness, 'event-details-time')?.textContent ?? '';
    expect(time).toContain('19:30');
    expect(time).not.toContain('–');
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
    const cutoff = '2026-12-20T18:00:00Z';
    const harness = await render(of(event({
      votingConfig: {
        votingCutoff: cutoff,
        responseOptions: ['Yes', 'Maybe', 'No'],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false
      }
    })));

    expect(byTestId(harness, 'event-details-voting')).not.toBeNull();
    const cutoffLabel = byTestId(harness, 'event-details-voting-cutoff')?.textContent ?? '';
    expect(cutoffLabel).toContain(formatVotingCutoff(cutoff));
    expect(cutoffLabel).toContain('2026');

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
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true
      }
    })));

    expect(byTestId(harness, 'event-details-voting-resolution')?.textContent).toContain('Automatic');
    expect(byTestId(harness, 'event-details-voting-members-can-add')?.textContent).toContain('Yes');
  });

  it('renders a malicious voting option label as text', async () => {
    const harness = await render(of(event({
      votingConfig: {
        votingCutoff: '2026-12-20T18:00:00Z',
        responseOptions: ['Yes', '<script>alert(1)</script>'],
        resolutionMode: 'AUTOMATIC',
        membersCanAddDates: true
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

  it('links back to the events board', async () => {
    const harness = await render(of(event()));

    expect(byTestId(harness, 'event-details-back')?.getAttribute('href')).toBe('/page/7/events');
  });
});
