import {Component, HostListener} from '@angular/core';
import {FormControl, Validators} from '@angular/forms';
import {HttpErrorResponse} from '@angular/common/http';
import {BehaviorSubject, Observable, of, Subject} from 'rxjs';
import {catchError, map, startWith, switchMap, tap} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {GroupMember} from '../../models/groups/group.models';

interface RosterState {
  members: GroupMember[];
  loading: boolean;
  failed: boolean;
}

interface AddMemberState {
  submitting: boolean;
  error: string | null;
}

@Component({
  selector: 'app-select-user',
  templateUrl: './select-user.component.html',
  styleUrls: ['./select-user.component.scss'],
})
export class SelectUserComponent {
  public isMobile: boolean = false;

  public readonly memberNameControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(50)]
  });

  public readonly rosterState$: Observable<RosterState>;
  public readonly selectedMember$: Observable<GroupMember | null>;
  public readonly addMemberState$: Observable<AddMemberState>;
  public readonly showAddMember$: Observable<boolean>;

  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);
  private readonly addMemberRequests$ = new Subject<string>();
  private readonly selectedMemberSubject = new BehaviorSubject<GroupMember | null>(null);
  private readonly showAddMemberSubject = new BehaviorSubject<boolean>(false);

  public constructor(
    private groupService: GroupService,
    private authService: AuthService,
  ) {
    this.selectedMember$ = this.selectedMemberSubject.asObservable();
    this.showAddMember$ = this.showAddMemberSubject.asObservable();
    this.rosterState$ = this.reloadRequests$.pipe(
      switchMap(() => this.requestRoster())
    );
    this.addMemberState$ = this.addMemberRequests$.pipe(
      switchMap(displayName => this.createMember(displayName)),
      startWith({submitting: false, error: null})
    );
  }

  public ngOnInit(): void {
    this.updateLayout();
  }

  @HostListener('window:resize')
  public onWindowResize(): void {
    this.updateLayout();
  }

  public selectMember(member: GroupMember): void {
    this.selectedMemberSubject.next(member);
  }

  public clearSelection(): void {
    this.selectedMemberSubject.next(null);
  }

  public openAddMember(): void {
    this.memberNameControl.reset();
    this.showAddMemberSubject.next(true);
  }

  public cancelAddMember(): void {
    this.showAddMemberSubject.next(false);
  }

  public submitMember(): void {
    const displayName = this.memberNameControl.value.trim();
    if (this.memberNameControl.invalid || !displayName) {
      this.memberNameControl.markAsTouched();
      return;
    }
    this.addMemberRequests$.next(displayName);
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  private updateLayout(): void {
    this.isMobile = window.innerWidth < 1024;
  }

  private requestRoster(): Observable<RosterState> {
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return of({members: [], loading: false, failed: true});
    }

    return this.groupService.getGroup(groupName).pipe(
      map(group => ({
        members: group.members ?? [],
        loading: false,
        failed: false
      })),
      startWith({members: [], loading: true, failed: false}),
      catchError(() => of({members: [], loading: false, failed: true}))
    );
  }

  private createMember(displayName: string): Observable<AddMemberState> {
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return of({submitting: false, error: 'Unable to add member right now.'});
    }

    return this.groupService.createMember(groupName, {displayName}).pipe(
      tap(member => {
        this.selectedMemberSubject.next(member);
        this.showAddMemberSubject.next(false);
        this.memberNameControl.reset();
        this.reloadRequests$.next();
      }),
      map(() => ({submitting: false, error: null})),
      startWith({submitting: true, error: null}),
      catchError(error => of({submitting: false, error: this.errorMessage(error)}))
    );
  }

  private errorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse && typeof error.error === 'string' && error.error.trim()) {
      return error.error;
    }
    return 'Unable to add member. Please try again.';
  }
}
