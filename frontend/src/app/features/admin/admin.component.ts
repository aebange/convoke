import {HttpErrorResponse} from '@angular/common/http';
import {Component, OnDestroy} from '@angular/core';
import {FormBuilder, FormGroup, Validators} from '@angular/forms';
import {Router} from '@angular/router';
import {BehaviorSubject, combineLatest, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap, take} from 'rxjs/operators';
import {
  AdminActionRequest,
  GroupDetail,
  GroupMember
} from '../../models/groups/group.models';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {MemberSessionService} from '../../services/member-session.service';
import {
  maxBytes,
  nonBlank,
  passwordContainsLetter,
  passwordContainsNumber,
  passwordMinLength
} from '../../utilities/validators';

interface RosterState {
  groupName: string | null;
  members: GroupMember[];
  loading: boolean;
  failed: boolean;
}

interface AdminStatus {
  tone: 'success' | 'error';
  message: string;
}

interface AdminViewState extends RosterState {
  unlocked: boolean;
  busy: boolean;
  status: AdminStatus | null;
  actorMemberId: number | null;
  deleteConfirmationVisible: boolean;
}

const GROUP_NAME_PATTERN = /^[a-zA-Z0-9_-]+$/;

@Component({
  selector: 'app-admin',
  templateUrl: './admin.component.html',
  styleUrls: ['./admin.component.scss']
})
export class AdminComponent implements OnDestroy {

  public readonly unlockForm: FormGroup;
  public readonly renameForm: FormGroup;
  public readonly passwordForm: FormGroup;
  public readonly adminPassphraseForm: FormGroup;
  public readonly addMemberForm: FormGroup;
  public readonly deleteForm: FormGroup;
  public readonly view$: Observable<AdminViewState>;

  private readonly rosterReload$ = new BehaviorSubject<void>(undefined);
  private readonly unlocked$ = new BehaviorSubject<boolean>(false);
  private readonly busy$ = new BehaviorSubject<boolean>(false);
  private readonly status$ = new BehaviorSubject<AdminStatus | null>(null);
  private readonly selectedActor$ = new BehaviorSubject<number | null>(null);
  private readonly deleteConfirmation$ = new BehaviorSubject<boolean>(false);

  private currentGroupName: string | null;
  private cachedPassphrase: string | null = null;

  public constructor(
    private formBuilder: FormBuilder,
    private groupService: GroupService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService,
    private router: Router
  ) {
    this.currentGroupName = this.authService.claims()?.groupName ?? null;

    this.unlockForm = this.formBuilder.group({
      actorMemberId: [null, Validators.required],
      adminPassphrase: ['', [Validators.required, nonBlank()]]
    });
    this.renameForm = this.formBuilder.group({
      newName: ['', [
        Validators.required,
        nonBlank(),
        Validators.maxLength(50),
        Validators.pattern(GROUP_NAME_PATTERN)
      ]]
    });
    this.passwordForm = this.formBuilder.group({
      newPassword: ['', [
        Validators.required,
        nonBlank(),
        passwordMinLength(8),
        passwordContainsLetter(),
        passwordContainsNumber(),
        maxBytes(72)
      ]]
    });
    this.adminPassphraseForm = this.formBuilder.group({
      newAdminPassphrase: ['', [
        Validators.required,
        nonBlank(),
        passwordMinLength(8),
        passwordContainsLetter(),
        passwordContainsNumber(),
        maxBytes(72)
      ]]
    });
    this.addMemberForm = this.formBuilder.group({
      displayName: ['', [Validators.required, nonBlank(), Validators.maxLength(50)]]
    });
    this.deleteForm = this.formBuilder.group({
      confirmationName: ['', [Validators.required, nonBlank()]]
    });

    this.memberSessionService.activeMember$.pipe(take(1)).subscribe(member => {
      if (member) {
        this.unlockForm.patchValue({actorMemberId: member.id});
      }
    });

    this.view$ = combineLatest([
      this.rosterReload$.pipe(switchMap(() => this.loadRoster())),
      this.unlocked$,
      this.busy$,
      this.status$,
      this.selectedActor$,
      this.deleteConfirmation$
    ]).pipe(
      map(([roster, unlocked, busy, status, actorMemberId, deleteConfirmationVisible]) => ({
        ...roster,
        unlocked,
        busy,
        status,
        actorMemberId,
        deleteConfirmationVisible
      }))
    );
  }

  public ngOnDestroy(): void {
    this.cachedPassphrase = null;
  }

  public lock(): void {
    this.cachedPassphrase = null;
    this.unlockForm.get('adminPassphrase')?.reset('');
    this.unlocked$.next(false);
    this.deleteConfirmation$.next(false);
    this.setStatus('success', 'Admin locked.');
  }

  public unlock(): void {
    if (!this.currentGroupName) {
      this.setStatus('error', 'Unable to identify the current group.');
      return;
    }
    if (this.unlockForm.invalid) {
      this.unlockForm.markAllAsTouched();
      return;
    }

    const actorMemberId = Number(this.unlockForm.value.actorMemberId);
    const adminPassphrase = String(this.unlockForm.value.adminPassphrase ?? '');
    this.setBusy(true);
    this.setStatus(null);

    this.groupService.verifyAdmin(this.currentGroupName, {adminPassphrase, actorMemberId})
      .subscribe({
        next: () => {
          this.cachedPassphrase = adminPassphrase;
          this.selectedActor$.next(actorMemberId);
          this.unlockForm.get('adminPassphrase')?.reset('');
          this.unlocked$.next(true);
          this.setBusy(false);
          this.setStatus('success', 'Admin unlocked.');
        },
        error: (error: HttpErrorResponse) => {
          this.setBusy(false);
          this.setStatus('error', this.errorMessage(error, 'Unable to unlock admin.'));
        }
      });
  }

  public renameGroup(): void {
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.renameForm.invalid) {
      this.renameForm.markAllAsTouched();
      return;
    }

    const newName = String(this.renameForm.value.newName ?? '').trim();
    this.setBusy(true);
    this.setStatus(null);

    this.groupService.renameGroup(this.currentGroupName, {...request, newName}).subscribe({
      next: response => {
        this.authService.adoptSession(response);
        this.currentGroupName = response.groupName;
        this.renameForm.reset();
        this.reloadRoster();
        this.setBusy(false);
        this.setStatus('success', 'Group renamed.');
      },
      error: (error: HttpErrorResponse) => {
        this.setBusy(false);
        this.setStatus('error', this.errorMessage(error, 'Unable to rename the group.'));
      }
    });
  }

  public changeGroupPassword(): void {
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.passwordForm.invalid) {
      this.passwordForm.markAllAsTouched();
      return;
    }

    const newPassword = String(this.passwordForm.value.newPassword ?? '');
    this.setBusy(true);
    this.setStatus(null);

    this.groupService.changeGroupPassword(this.currentGroupName, {...request, newPassword}).subscribe({
      next: () => {
        this.passwordForm.reset();
        this.setBusy(false);
        this.setStatus('success', 'Group password changed.');
      },
      error: (error: HttpErrorResponse) => {
        this.setBusy(false);
        this.setStatus('error', this.errorMessage(error, 'Unable to change the group password.'));
      }
    });
  }

  public changeAdminPassphrase(): void {
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.adminPassphraseForm.invalid) {
      this.adminPassphraseForm.markAllAsTouched();
      return;
    }

    const newAdminPassphrase = String(this.adminPassphraseForm.value.newAdminPassphrase ?? '');
    this.setBusy(true);
    this.setStatus(null);

    this.groupService.changeAdminPassphrase(this.currentGroupName, {...request, newAdminPassphrase}).subscribe({
      next: () => {
        this.cachedPassphrase = null;
        this.adminPassphraseForm.reset();
        this.unlockForm.get('adminPassphrase')?.reset('');
        this.unlocked$.next(false);
        this.deleteConfirmation$.next(false);
        this.setBusy(false);
        this.setStatus('success', 'Admin passphrase changed. Unlock again with the new passphrase.');
      },
      error: (error: HttpErrorResponse) => {
        this.setBusy(false);
        this.setStatus('error', this.errorMessage(error, 'Unable to change the admin passphrase.'));
      }
    });
  }

  public addMember(): void {
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.addMemberForm.invalid) {
      this.addMemberForm.markAllAsTouched();
      return;
    }

    const displayName = String(this.addMemberForm.value.displayName ?? '').trim();
    this.setBusy(true);
    this.setStatus(null);

    this.groupService.addMemberAsAdmin(this.currentGroupName, {...request, displayName}).subscribe({
      next: () => {
        this.addMemberForm.reset();
        this.reloadRoster();
        this.setBusy(false);
        this.setStatus('success', 'Member added.');
      },
      error: (error: HttpErrorResponse) => {
        this.setBusy(false);
        this.setStatus('error', this.errorMessage(error, 'Unable to add the member.'));
      }
    });
  }

  public removeMember(member: GroupMember): void {
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName || member.id === request.actorMemberId) {
      return;
    }

    this.setBusy(true);
    this.setStatus(null);

    this.groupService.removeMemberAsAdmin(this.currentGroupName, member.id, request).subscribe({
      next: () => {
        this.reloadRoster();
        this.setBusy(false);
        this.setStatus('success', 'Member removed.');
      },
      error: (error: HttpErrorResponse) => {
        this.setBusy(false);
        this.setStatus('error', this.errorMessage(error, 'Unable to remove the member.'));
      }
    });
  }

  public showDeleteConfirmation(): void {
    this.deleteForm.reset();
    this.deleteConfirmation$.next(true);
  }

  public cancelDelete(): void {
    this.deleteConfirmation$.next(false);
    this.deleteForm.reset();
  }

  public deleteGroup(): void {
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.deleteForm.invalid) {
      this.deleteForm.markAllAsTouched();
      return;
    }

    const confirmationName = String(this.deleteForm.value.confirmationName ?? '').trim();
    if (confirmationName !== this.currentGroupName) {
      this.setStatus('error', 'Type the group name exactly to confirm deletion.');
      return;
    }

    this.setBusy(true);
    this.setStatus(null);

    this.groupService.deleteGroupAsAdmin(this.currentGroupName, request).subscribe({
      next: () => {
        this.cachedPassphrase = null;
        this.unlocked$.next(false);
        this.deleteConfirmation$.next(false);
        this.authService.logout();
        this.memberSessionService.clearActiveMember();
        this.router.navigate(['']);
      },
      error: (error: HttpErrorResponse) => {
        this.setBusy(false);
        this.setStatus('error', this.errorMessage(error, 'Unable to delete the group.'));
      }
    });
  }

  public retry(): void {
    this.reloadRoster();
  }

  public trackMemberById(_index: number, member: GroupMember): number {
    return member.id;
  }

  private loadRoster(): Observable<RosterState> {
    if (!this.currentGroupName) {
      return of({groupName: null, members: [], loading: false, failed: true});
    }

    return this.groupService.getGroup(this.currentGroupName).pipe(
      map((group: GroupDetail) => ({
        groupName: group.name,
        members: group.members ?? [],
        loading: false,
        failed: false
      })),
      startWith({
        groupName: this.currentGroupName,
        members: [],
        loading: true,
        failed: false
      }),
      catchError(() => of({
        groupName: this.currentGroupName,
        members: [],
        loading: false,
        failed: true
      }))
    );
  }

  private reloadRoster(): void {
    this.rosterReload$.next();
  }

  private currentAdminRequest(): AdminActionRequest | null {
    if (this.cachedPassphrase === null) {
      this.setStatus('error', 'Unlock admin before making changes.');
      return null;
    }
    const actorMemberId = this.selectedActor$.value;
    if (actorMemberId === null) {
      this.setStatus('error', 'Select the acting member before making changes.');
      return null;
    }
    return {adminPassphrase: this.cachedPassphrase, actorMemberId};
  }

  private setBusy(busy: boolean): void {
    this.busy$.next(busy);
  }

  private setStatus(tone: 'success' | 'error' | null, message = ''): void {
    this.status$.next(tone ? {tone, message} : null);
  }

  private errorMessage(error: HttpErrorResponse, fallback: string): string {
    if (error.status === 403) {
      return 'Incorrect admin passphrase.';
    }
    if (error.status < 500 && typeof error.error === 'string' && error.error.trim().length > 0) {
      return error.error;
    }
    return fallback;
  }
}
