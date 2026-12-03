import {Component, HostListener, OnDestroy} from '@angular/core';
import {FormControl, Validators} from '@angular/forms';
import {BehaviorSubject, Observable, of, Subject} from 'rxjs';
import {catchError, map, shareReplay, startWith, switchMap, takeUntil} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {GroupMember} from '../../models/groups/group.models';
import {
  SelectionCandidate,
  SelectionStep
} from '../../models/select-user-page/selection.model';

interface RosterState {
  members: GroupMember[];
  loading: boolean;
  failed: boolean;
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
    validators: [Validators.required, Validators.maxLength(50)]
  });

  public readonly rosterState$: Observable<RosterState>;
  public readonly candidate$: Observable<SelectionCandidate | null>;
  public readonly selectedMember$: Observable<GroupMember | null>;
  public readonly step$: Observable<SelectionStep>;
  public readonly addFormError$: Observable<string | null>;

  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);
  private readonly stepSubject = new BehaviorSubject<SelectionStep>('roster');
  private readonly candidateSubject = new BehaviorSubject<SelectionCandidate | null>(null);
  private readonly addFormErrorSubject = new BehaviorSubject<string | null>(null);
  private readonly destroySubject = new Subject<void>();
  private latestMembers: GroupMember[] = [];

  public constructor(
    private groupService: GroupService,
    private authService: AuthService,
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
    this.addFormErrorSubject.next(null);
    this.candidateSubject.next({kind: 'existing', member});
    this.stepSubject.next('confirm');
  }

  public clearSelection(): void {
    this.candidateSubject.next(null);
    this.addFormErrorSubject.next(null);
    this.stepSubject.next('roster');
  }

  public openAddMember(): void {
    this.memberNameControl.reset();
    this.addFormErrorSubject.next(null);
    this.stepSubject.next('add');
  }

  public cancelAddMember(): void {
    this.clearSelection();
  }

  public submitMember(): void {
    const displayName = this.memberNameControl.value.trim();
    if (this.memberNameControl.invalid || !displayName) {
      this.memberNameControl.markAsTouched();
      return;
    }
    if (this.isKnownMember(displayName)) {
      this.addFormErrorSubject.next('Member names must be unique');
      return;
    }

    this.addFormErrorSubject.next(null);
    this.memberNameControl.reset();
    this.candidateSubject.next({kind: 'draft', displayName});
    this.stepSubject.next('confirm');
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
      createdAt: ''
    };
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
