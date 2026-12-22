import {Component} from '@angular/core';
import {BehaviorSubject, combineLatest, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {EventsService} from '../../services/events.service';
import {MemberSessionService} from '../../services/member-session.service';
import {EventStatus, EventSummary} from '../../models/events/event.models';
import {
  findConfirmedDate,
  formatEventDateAndTime,
  formatEventTime,
  formatVotingCutoff,
  formatVotingCutoffAbsolute
} from '../../utilities/event-time';
import {browserTimeZone} from '../../utilities/timezones';

interface EventsLoadState {
  groupId: number | null;
  events: EventSummary[];
  loading: boolean;
  failed: boolean;
}

interface EventsState extends EventsLoadState {
  archivedCount: number;
  showArchived: boolean;
  viewerZone: string;
}

@Component({
  selector: 'app-events',
  templateUrl: './events.component.html',
  styleUrls: ['./events.component.scss']
})
export class EventsComponent {

  public readonly state$: Observable<EventsState>;
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);
  private readonly showArchived$ = new BehaviorSubject<boolean>(false);

  public constructor(
    private eventsService: EventsService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService,
  ) {
    const load$ = this.reloadRequests$.pipe(
      switchMap(() => this.requestEvents())
    );
    this.state$ = combineLatest([
      load$,
      this.showArchived$,
      this.memberSessionService.activeMember$
    ]).pipe(
      map(([state, showArchived, member]) => {
        const archivedCount = state.events.filter(event => event.archived).length;
        return {
          ...state,
          events: showArchived ? state.events : state.events.filter(event => !event.archived),
          archivedCount,
          showArchived,
          viewerZone: member?.timeZone ?? browserTimeZone()
        };
      })
    );
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public toggleArchived(): void {
    this.showArchived$.next(!this.showArchived$.value);
  }

  public trackById(_index: number, event: EventSummary): number {
    return event.id;
  }

  public scheduleLabel(event: EventSummary, viewerZone: string): string {
    if (event.status === 'CANCELLED') {
      return '';
    }
    if (event.votingConfig && event.dates.length > 0) {
      return `${event.dates.length} dates proposed · ${formatEventTime(event, viewerZone)}`;
    }
    if (event.status === 'CONFIRMED') {
      const date = findConfirmedDate(event);
      if (date) {
        return formatEventDateAndTime(event, date.date, viewerZone);
      }
    }
    return '';
  }

  public votingCutoffLabel(event: EventSummary, viewerZone: string): string {
    if (!event.votingConfig) {
      return '';
    }
    const cutoff = event.votingConfig.votingCutoff;
    const relative = formatVotingCutoff(
      cutoff,
      new Date(),
      event.status === 'CONFIRMED' ? event.confirmedAt : null);
    const absolute = formatVotingCutoffAbsolute(cutoff, viewerZone);
    return absolute ? `${relative} · ${absolute}` : relative;
  }

  public statusLabel(status: EventStatus): string {
    if (status === 'CANCELLED') {
      return 'Cancelled';
    }
    return status === 'CONFIRMED' ? 'Confirmed' : 'Proposed';
  }

  public statusClass(status: EventStatus): string {
    if (status === 'CANCELLED') {
      return 'rounded-full bg-gray-100 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-gray-600';
    }
    return status === 'CONFIRMED'
      ? 'rounded-full bg-secondary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-secondary-700'
      : 'rounded-full bg-primary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-primary';
  }

  private requestEvents(): Observable<EventsLoadState> {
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
