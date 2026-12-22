import {Component, HostListener, OnDestroy} from '@angular/core';
import {FormControl, Validators} from '@angular/forms';
import {HttpErrorResponse} from '@angular/common/http';
import {BehaviorSubject, from, merge, Observable, of, Subject} from 'rxjs';
import {
  catchError,
  finalize,
  map,
  shareReplay,
  startWith,
  switchMap,
  takeUntil,
  tap
} from 'rxjs/operators';
import {Router} from '@angular/router';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {MemberSessionService} from '../../services/member-session.service';
import {GroupMember} from '../../models/groups/group.models';
import {TIME_ZONES, browserTimeZone} from '../../utilities/timezones';
import {
  SelectionCandidate,
  SelectionStep
} from '../../models/select-user-page/selection.model';

interface RosterState {
  members: GroupMember[];
  loading: boolean;
  failed: boolean;
}

interface CommitState {
  submitting: boolean;
  error: string | null;
}

@Component({
  selector: 'app-select-user',
  templateUrl: './select-user.component.html',
  styleUrls: ['./select-user.component.scss'],
})
export class SelectUserComponent implements OnDestroy {
  public isMobile: boolean = false;

  public readonly memberNameControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(50), Validators.pattern(/\S/)]
  });

  public readonly timeZoneControl = new FormControl(browserTimeZone(), {
    nonNullable: true,
    validators: [Validators.required]
  });

  public readonly timeZones = TIME_ZONES;

  public readonly rosterState$: Observable<RosterState>;
  public readonly candidate$: Observable<SelectionCandidate | null>;
  public readonly selectedMember$: Observable<GroupMember | null>;
  public readonly step$: Observable<SelectionStep>;
  public readonly addFormError$: Observable<string | null>;
  public readonly commitState$: Observable<CommitState>;

  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);
  private readonly continueRequests$ = new Subject<SelectionCandidate>();
  private readonly commitResetRequests$ = new Subject<void>();
  private commitInFlight: boolean = false;
  private readonly stepSubject = new BehaviorSubject<SelectionStep>('roster');
  private readonly candidateSubject = new BehaviorSubject<SelectionCandidate | null>(null);
  private readonly addFormErrorSubject = new BehaviorSubject<string | null>(null);
  private readonly destroySubject = new Subject<void>();
  private latestMembers: GroupMember[] = [];

  public constructor(
    private groupService: GroupService,
    private authService: AuthService,
    private router: Router,
    private memberSessionService: MemberSessionService,
  ) {
    this.step$ = this.stepSubject.asObservable();
    this.addFormError$ = this.addFormErrorSubject.asObservable();
    this.candidate$ = this.candidateSubject.asObservable();
    this.selectedMember$ = this.candidateSubject.pipe(
      map(candidate => this.toDisplayMember(candidate))
    );
    this.rosterState$ = this.reloadRequests$.pipe(
      switchMap(() => this.requestRoster()),
      takeUntil(this.destroySubject),
      shareReplay({bufferSize: 1, refCount: false})
    );
    this.commitState$ = merge(
      this.commitResetRequests$.pipe(map(() => ({submitting: false, error: null}))),
      this.continueRequests$.pipe(
        switchMap(candidate => this.commitCandidate(candidate))
      )
    ).pipe(
      startWith({submitting: false, error: null})
    );
  }

  public ngOnDestroy(): void {
    this.destroySubject.next();
    this.destroySubject.complete();
  }

  public ngOnInit(): void {
    this.updateLayout();
  }

  @HostListener('window:resize')
  public onWindowResize(): void {
    this.updateLayout();
  }

  public selectMember(member: GroupMember): void {
    if (this.commitInFlight) {
      return;
    }
    this.commitResetRequests$.next();
    this.addFormErrorSubject.next(null);
    this.candidateSubject.next({kind: 'existing', member});
    this.stepSubject.next('confirm');
  }

  public clearSelection(): void {
    if (this.commitInFlight) {
      return;
    }
    this.commitResetRequests$.next();
    this.candidateSubject.next(null);
    this.addFormErrorSubject.next(null);
    this.stepSubject.next('roster');
  }

  public openAddMember(): void {
    if (this.commitInFlight) {
      return;
    }
    this.commitResetRequests$.next();
    this.memberNameControl.reset();
    this.timeZoneControl.setValue(browserTimeZone());
    this.timeZoneControl.markAsUntouched();
    this.addFormErrorSubject.next(null);
    this.stepSubject.next('add');
  }

  public cancelAddMember(): void {
    this.clearSelection();
  }

  public submitMember(): void {
    if (this.commitInFlight) {
      return;
    }
    const displayName = this.memberNameControl.value.trim();
    if (this.memberNameControl.invalid || !displayName) {
      this.memberNameControl.markAsTouched();
      return;
    }
    const timeZone = this.timeZoneControl.value;
    if (this.timeZoneControl.invalid || !timeZone) {
      this.timeZoneControl.markAsTouched();
      return;
    }
    if (this.isKnownMember(displayName)) {
      this.addFormErrorSubject.next('Member names must be unique');
      return;
    }

    this.addFormErrorSubject.next(null);
    this.memberNameControl.reset();
    this.candidateSubject.next({kind: 'draft', displayName, timeZone});
    this.stepSubject.next('confirm');
  }

  public continueSelection(): void {
    if (this.commitInFlight) {
      return;
    }
    const candidate = this.candidateSubject.getValue();
    if (candidate) {
      this.commitResetRequests$.next();
      this.commitInFlight = true;
      this.continueRequests$.next(candidate);
    }
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  private updateLayout(): void {
    this.isMobile = window.innerWidth < 1024;
  }

  private isKnownMember(displayName: string): boolean {
    const normalized = displayName.toLowerCase();
    return this.latestMembers.some(member => member.displayName.trim().toLowerCase() === normalized);
  }

  private toDisplayMember(candidate: SelectionCandidate | null): GroupMember | null {
    if (!candidate) {
      return null;
    }
    if (candidate.kind === 'existing') {
      return candidate.member;
    }
    return {
      id: -1,
      groupId: 0,
      displayName: candidate.displayName,
      avatar: 'default',
      timeZone: candidate.timeZone,
      createdAt: ''
    };
  }

  private commitCandidate(candidate: SelectionCandidate): Observable<CommitState> {
    const groupId = this.authService.groupId();
    if (groupId === null) {
      return of({submitting: false, error: 'Unable to continue right now.'}).pipe(
        finalize(() => this.commitInFlight = false)
      );
    }

    if (candidate.kind === 'existing') {
      this.memberSessionService.setActiveMember(candidate.member);
      return from(this.router.navigate(['/page', groupId, 'events'])).pipe(
        map(() => ({submitting: false, error: null})),
        startWith({submitting: true, error: null}),
        catchError(() => of({submitting: false, error: 'Unable to continue right now.'})),
        finalize(() => this.commitInFlight = false)
      );
    }

    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return of({submitting: false, error: 'Unable to add member right now.'}).pipe(
        finalize(() => this.commitInFlight = false)
      );
    }

    return this.groupService.createMember(groupName, {
      displayName: candidate.displayName,
      timeZone: candidate.timeZone
    }).pipe(
      tap(member => {
        this.memberSessionService.setActiveMember(member);
        this.candidateSubject.next({kind: 'existing', member});
        this.reloadRequests$.next();
      }),
      switchMap(() => from(this.router.navigate(['/page', groupId, 'events'])).pipe(
        map(() => ({submitting: false, error: null})),
        catchError(() => of({
          submitting: false,
          error: 'Member added, but the group could not be opened. Please try again.'
        }))
      )),
      startWith({submitting: true, error: null}),
      catchError(error => of({submitting: false, error: this.errorMessage(error)})),
      finalize(() => this.commitInFlight = false)
    );
  }

  private errorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse
      && error.status >= 400
      && error.status < 500
      && typeof error.error === 'string'
      && error.error.trim()) {
      return error.error;
    }
    return 'Unable to add member. Please try again.';
  }

  private requestRoster(): Observable<RosterState> {
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return of({members: [], loading: false, failed: true});
    }

    return this.groupService.getGroup(groupName).pipe(
      map(group => {
        const members = group.members ?? [];
        this.latestMembers = members;
        return {
          members,
          loading: false,
          failed: false
        };
      }),
      startWith({members: [], loading: true, failed: false}),
      catchError(() => of({members: [], loading: false, failed: true}))
    );
  }
}
