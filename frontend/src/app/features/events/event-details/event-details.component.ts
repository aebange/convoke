import {Component} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {ActivatedRoute} from '@angular/router';
import {BehaviorSubject, combineLatest, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../../services/auth.service';
import {EventsService} from '../../../services/events.service';
import {EventStatus, EventSummary, ResolutionMode} from '../../../models/events/event.models';
import {formatEventTime, formatVotingCutoff} from '../../../utilities/event-time';

interface EventDetailsState {
  event: EventSummary | null;
  loading: boolean;
  failed: boolean;
  notFound: boolean;
}

@Component({
  selector: 'app-event-details',
  templateUrl: './event-details.component.html',
  styleUrls: ['./event-details.component.scss']
})
export class EventDetailsComponent {

  public readonly state$: Observable<EventDetailsState>;
  public readonly groupId: number | null;
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);

  public constructor(
    private route: ActivatedRoute,
    private eventsService: EventsService,
    private authService: AuthService
  ) {
    const claims = this.authService.claims();
    this.groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;

    this.state$ = combineLatest([this.route.paramMap, this.reloadRequests$]).pipe(
      switchMap(([params]) => this.requestEvent(params.get('eventId')))
    );
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public statusLabel(status: EventStatus): string {
    return status === 'CONFIRMED' ? 'Confirmed' : 'Proposed';
  }

  public eventTimeLabel(event: EventSummary): string {
    return formatEventTime(event);
  }

  public votingCutoffLabel(event: EventSummary): string {
    return event.votingConfig ? formatVotingCutoff(event.votingConfig.votingCutoff) : '';
  }

  public resolutionModeLabel(mode: ResolutionMode): string {
    return mode === 'MANUAL' ? 'Manual' : 'Automatic';
  }

  public statusClass(status: EventStatus): string {
    return status === 'CONFIRMED'
      ? 'rounded-full bg-secondary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-secondary-700'
      : 'rounded-full bg-primary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-primary';
  }

  private requestEvent(rawEventId: string | null): Observable<EventDetailsState> {
    const groupName = this.authService.claims()?.groupName;
    const eventId = rawEventId !== null ? Number(rawEventId) : NaN;

    if (!Number.isInteger(eventId) || eventId <= 0) {
      return of({event: null, loading: false, failed: false, notFound: true});
    }

    if (!groupName || this.groupId === null) {
      return of({event: null, loading: false, failed: true, notFound: false});
    }

    return this.eventsService.get(groupName, eventId).pipe(
      map((event: EventSummary) => ({event, loading: false, failed: false, notFound: false})),
      startWith({event: null, loading: true, failed: false, notFound: false}),
      catchError((error: HttpErrorResponse) => of({
        event: null,
        loading: false,
        failed: error.status !== 404,
        notFound: error.status === 404
      }))
    );
  }
}
