import {Component} from '@angular/core';
import {BehaviorSubject, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {AvailabilityService} from '../../services/availability.service';
import {AvailabilityEntry} from '../../models/availability/availability.models';

export interface MemberAvailability {
  memberId: number;
  displayName: string;
  weekly: AvailabilityEntry[];
  days: AvailabilityEntry[];
  blocks: AvailabilityEntry[];
}

interface AvailabilityState {
  members: MemberAvailability[];
  loading: boolean;
  failed: boolean;
}

const WEEKDAY_LABELS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

@Component({
  selector: 'app-availability',
  templateUrl: './availability.component.html',
  styleUrls: ['./availability.component.scss']
})
export class AvailabilityComponent {

  public readonly state$: Observable<AvailabilityState>;
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);

  public constructor(
    private availabilityService: AvailabilityService,
    private authService: AuthService,
  ) {
    this.state$ = this.reloadRequests$.pipe(
      switchMap(() => this.requestAvailability())
    );
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public trackByMemberId(_index: number, member: MemberAvailability): number {
    return member.memberId;
  }

  public trackByEntryId(_index: number, entry: AvailabilityEntry): number {
    return entry.id;
  }

  public weekdayLabel(dayOfWeek: number | null): string {
    if (dayOfWeek === null || dayOfWeek < 1 || dayOfWeek > 7) {
      return '';
    }
    return WEEKDAY_LABELS[dayOfWeek - 1];
  }

  public timeRange(entry: AvailabilityEntry): string {
    if (!entry.startTime || !entry.endTime) {
      return 'all day';
    }
    return `${shortTime(entry.startTime)} – ${shortTime(entry.endTime)}`;
  }

  public statusLabel(status: string): string {
    return status === 'BUSY' ? 'Busy' : 'Free';
  }

  private requestAvailability(): Observable<AvailabilityState> {
    const groupName = this.authService.claims()?.groupName;

    if (!groupName) {
      return of({members: [], loading: false, failed: true});
    }

    return this.availabilityService.list(groupName).pipe(
      map((entries: AvailabilityEntry[]) => ({
        members: groupByMember(entries),
        loading: false,
        failed: false
      })),
      startWith({members: [], loading: true, failed: false}),
      catchError(() => of({members: [], loading: false, failed: true}))
    );
  }
}

function shortTime(value: string): string {
  return value.slice(0, 5);
}

function groupByMember(entries: AvailabilityEntry[]): MemberAvailability[] {
  const byMember = new Map<number, MemberAvailability>();

  for (const entry of entries) {
    let member = byMember.get(entry.memberId);
    if (!member) {
      member = {
        memberId: entry.memberId,
        displayName: entry.displayName,
        weekly: [],
        days: [],
        blocks: []
      };
      byMember.set(entry.memberId, member);
    }

    if (entry.kind === 'WEEKLY') {
      member.weekly.push(entry);
    } else if (entry.kind === 'DAY') {
      member.days.push(entry);
    } else if (entry.kind === 'BLOCK') {
      member.blocks.push(entry);
    }
  }

  const members = Array.from(byMember.values());
  members.sort((first, second) => first.displayName.localeCompare(second.displayName));

  for (const member of members) {
    member.weekly.sort((first, second) => (first.dayOfWeek ?? 0) - (second.dayOfWeek ?? 0));
    member.days.sort((first, second) => (first.date ?? '').localeCompare(second.date ?? ''));
    member.blocks.sort((first, second) =>
      `${first.date ?? ''} ${first.startTime ?? ''}`.localeCompare(`${second.date ?? ''} ${second.startTime ?? ''}`));
  }

  return members;
}
