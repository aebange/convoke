import {Component} from '@angular/core';
import {BehaviorSubject, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {GroupHistoryService} from '../../services/group-history.service';
import {GroupHistoryEntry} from '../../models/history/group-history-entry.model';

interface HistoryState {
  entries: GroupHistoryEntry[];
  loading: boolean;
  failed: boolean;
}

@Component({
  selector: 'app-history',
  templateUrl: './history.component.html',
  styleUrls: ['./history.component.scss']
})
export class HistoryComponent {

  public readonly state$: Observable<HistoryState>;
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);

  public constructor(
    private groupHistoryService: GroupHistoryService,
    private authService: AuthService,
  ) {
    this.state$ = this.reloadRequests$.pipe(
      switchMap(() => this.requestHistory())
    );
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public trackById(_index: number, entry: GroupHistoryEntry): number {
    return entry.id;
  }

  public actionLabel(action: string): string {
    if (action === 'MEMBER_ADDED') {
      return 'Member added';
    }
    if (action === 'EVENT_DATE_ADDED') {
      return 'Date added';
    }
    if (action === 'EVENT_VOTE_CAST') {
      return 'Vote cast';
    }
    if (action === 'EVENT_RSVP_SET') {
      return 'RSVP set';
    }

    const readable = action ? action.replace(/_/g, ' ').trim().toLowerCase() : '';
    return readable ? readable.charAt(0).toUpperCase() + readable.slice(1) : 'Activity';
  }

  private requestHistory(): Observable<HistoryState> {
    const groupName = this.authService.claims()?.groupName;

    if (!groupName) {
      return of({entries: [], loading: false, failed: true});
    }

    return this.groupHistoryService.getHistory(groupName).pipe(
      map((entries: GroupHistoryEntry[]) => ({entries, loading: false, failed: false})),
      startWith({entries: [], loading: true, failed: false}),
      catchError(() => of({entries: [], loading: false, failed: true}))
    );
  }
}
