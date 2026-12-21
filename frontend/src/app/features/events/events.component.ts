import {Component} from '@angular/core';
import {BehaviorSubject, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {EventsService} from '../../services/events.service';
import {EventStatus, EventSummary} from '../../models/events/event.models';
import {
  findConfirmedDate,
  formatEventDateAndTime,
  formatEventTime,
  formatVotingCutoff
} from '../../utilities/event-time';

interface EventsState {
  groupId: number | null;
  events: EventSummary[];
  loading: boolean;
  failed: boolean;
}

@Component({
  selector: 'app-events',
  templateUrl: './events.component.html',
  styleUrls: ['./events.component.scss']
})
export class EventsComponent {

  public readonly state$: Observable<EventsState>;
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);

  public constructor(
    private eventsService: EventsService,
    private authService: AuthService,
  ) {
    this.state$ = this.reloadRequests$.pipe(
      switchMap(() => this.requestEvents())
    );
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public trackById(_index: number, event: EventSummary): number {
    return event.id;
  }

  public scheduleLabel(event: EventSummary): string {
    if (event.votingConfig && event.dates.length > 0) {
      return `${event.dates.length} dates proposed · ${formatEventTime(event)}`;
    }
    if (event.status === 'CONFIRMED') {
      const date = findConfirmedDate(event);
      if (date) {
        return formatEventDateAndTime(event, date.date);
      }
    }
    return '';
  }

  public votingCutoffLabel(event: EventSummary): string {
    return event.votingConfig
      ? formatVotingCutoff(
        event.votingConfig.votingCutoff,
        new Date(),
        event.status === 'CONFIRMED' ? event.confirmedAt : null)
      : '';
  }

  public statusLabel(status: EventStatus): string {
    return status === 'CONFIRMED' ? 'Confirmed' : 'Proposed';
  }

  public statusClass(status: EventStatus): string {
    return status === 'CONFIRMED'
      ? 'rounded-full bg-secondary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-secondary-700'
      : 'rounded-full bg-primary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-primary';
  }

  private requestEvents(): Observable<EventsState> {
    const claims = this.authService.claims();
    const groupName = claims?.groupName;
    const groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;

    if (!groupName || groupId === null) {
      return of({groupId: null, events: [], loading: false, failed: true});
    }

    return this.eventsService.list(groupName).pipe(
      map((events: EventSummary[]) => ({groupId, events, loading: false, failed: false})),
      startWith({groupId, events: [], loading: true, failed: false}),
      catchError(() => of({groupId, events: [], loading: false, failed: true}))
    );
  }
}
