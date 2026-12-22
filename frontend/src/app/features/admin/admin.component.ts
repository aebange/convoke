import {HttpErrorResponse} from '@angular/common/http';
import {Component, DestroyRef, OnDestroy} from '@angular/core';
import {
  AbstractControl,
  FormBuilder,
  FormControl,
  FormGroup,
  FormGroupDirective,
  NgForm,
  ValidationErrors,
  Validators
} from '@angular/forms';
import {ErrorStateMatcher} from '@angular/material/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {Router} from '@angular/router';
import {BehaviorSubject, combineLatest, Observable, of, takeWhile, timer} from 'rxjs';
import {catchError, distinctUntilChanged, map, shareReplay, startWith, switchMap} from 'rxjs/operators';
import {
  ActiveMember,
  AdminActionRequest,
  GroupDetail,
  GroupMember
} from '../../models/groups/group.models';
import {AuthService} from '../../services/auth.service';
import {AdminThrottledError, GroupService} from '../../services/group.service';
import {MemberSessionService} from '../../services/member-session.service';
import {TIME_ZONES, browserTimeZone} from '../../utilities/timezones';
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

interface AdminThrottleState {
  until: number;
}

interface ThrottleStatus {
  throttled: boolean;
  throttleMessage: string | null;
}

interface AdminViewState extends RosterState {
  activeMember: ActiveMember | null;
  unlocked: boolean;
  busy: boolean;
  status: AdminStatus | null;
  deleteConfirmationVisible: boolean;
  throttled: boolean;
  throttleMessage: string | null;
}

type FieldStatus = 'none' | 'pending' | 'valid' | 'invalid';
type PassphraseVerification = 'idle' | 'checking' | 'rejected';
type StatusField = 'adminPassphrase' | 'newName' | 'newPassword'
  | 'newAdminPassphrase' | 'displayName' | 'timeZone' | 'confirmationName';

const GROUP_NAME_PATTERN = /^[a-zA-Z0-9_-]+$/;

class ShowOnDirtyErrorStateMatcher implements ErrorStateMatcher {
  public isErrorState(control: FormControl | null, form: FormGroupDirective | NgForm | null): boolean {
    return !!control && control.invalid && (control.dirty || control.touched || !!form?.submitted);
  }
}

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
  public readonly errorStateMatcher = new ShowOnDirtyErrorStateMatcher();
  public readonly timeZones = TIME_ZONES;

  public openPopover: StatusField | null = null;

  private readonly rosterReload$ = new BehaviorSubject<void>(undefined);
  private readonly unlocked$ = new BehaviorSubject<boolean>(false);
  private readonly busy$ = new BehaviorSubject<boolean>(false);
  private readonly status$ = new BehaviorSubject<AdminStatus | null>(null);
  private readonly deleteConfirmation$ = new BehaviorSubject<boolean>(false);
  private readonly throttleDeadline$ = new BehaviorSubject<AdminThrottleState | null>(null);

  private currentGroupName: string | null;
  private cachedPassphrase: string | null = null;
  private activeMemberSnapshot: ActiveMember | null = null;
  private passphraseVerification: PassphraseVerification = 'idle';
  private readonly confirmationNameValidator = (control: AbstractControl): ValidationErrors | null => {
    if (control.value === null || control.value === undefined || control.value === '') {
      return null;
    }
    return control.value === this.currentGroupName ? null : {confirmationMismatch: true};
  };

  public constructor(
    private formBuilder: FormBuilder,
    private groupService: GroupService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService,
    private router: Router,
    private destroyRef: DestroyRef
  ) {
    this.currentGroupName = this.authService.claims()?.groupName ?? null;

    this.unlockForm = this.formBuilder.group({
      adminPassphrase: ['', [
        Validators.required,
        nonBlank(),
        passwordMinLength(8),
        passwordContainsLetter(),
        passwordContainsNumber(),
        maxBytes(72)
      ]]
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
      displayName: ['', [Validators.required, nonBlank(), Validators.maxLength(50)]],
      timeZone: [browserTimeZone(), [Validators.required]]
    });
    this.deleteForm = this.formBuilder.group({
      confirmationName: ['', [
        Validators.required,
        nonBlank(),
        this.confirmationNameValidator
      ]]
    });

    this.adminPassphraseControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.resetPassphraseVerification());

    const roster$ = this.rosterReload$.pipe(
      switchMap(() => this.loadRoster()),
      shareReplay({bufferSize: 1, refCount: true})
    );
    const activeMemberState$ = combineLatest([
      roster$,
      this.memberSessionService.activeMember$
    ]).pipe(
      map(([roster, sessionMember]) => this.resolveActiveMember(roster, sessionMember)),
      distinctUntilChanged((previous, current) =>
        previous?.id === current?.id
        && previous?.groupId === current?.groupId
        && previous?.displayName === current?.displayName)
    );

    const throttleStatus$ = this.throttleDeadline$.pipe(
      switchMap((config: AdminThrottleState | null) => {
        if (config === null) {
          return of<ThrottleStatus>({throttled: false, throttleMessage: null});
        }
        return timer(0, 1000).pipe(
          map(() => Math.max(0, Math.ceil((config.until - Date.now()) / 1000))),
          takeWhile((remaining: number) => remaining > 0, true),
          map((remaining: number): ThrottleStatus => remaining > 0
            ? {
                throttled: true,
                throttleMessage: `Too many failed attempts. Try again in ${this.formatRetryAfter(remaining)}.`
              }
            : {throttled: false, throttleMessage: null})
        );
      })
    );

    this.view$ = combineLatest([
      roster$,
      this.unlocked$,
      this.busy$,
      this.status$,
      activeMemberState$,
      this.deleteConfirmation$,
      throttleStatus$
    ]).pipe(
      map(([roster, unlocked, busy, status, activeMember, deleteConfirmationVisible, throttle]) => ({
        ...roster,
        activeMember,
        unlocked: unlocked && activeMember !== null,
        busy,
        status,
        deleteConfirmationVisible,
        throttled: throttle.throttled,
        throttleMessage: throttle.throttleMessage
      }))
    );

    activeMemberState$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(activeMember => this.applyActiveMember(activeMember));
  }

  public ngOnDestroy(): void {
    this.cachedPassphrase = null;
  }

  public get adminPassphraseControl(): FormControl {
    return this.unlockForm.get('adminPassphrase') as FormControl;
  }

  public get newNameControl(): FormControl {
    return this.renameForm.get('newName') as FormControl;
  }

  public get newPasswordControl(): FormControl {
    return this.passwordForm.get('newPassword') as FormControl;
  }

  public get newAdminPassphraseControl(): FormControl {
    return this.adminPassphraseForm.get('newAdminPassphrase') as FormControl;
  }

  public get displayNameControl(): FormControl {
    return this.addMemberForm.get('displayName') as FormControl;
  }

  public get timeZoneControl(): FormControl {
    return this.addMemberForm.get('timeZone') as FormControl;
  }

  public get confirmationNameControl(): FormControl {
    return this.deleteForm.get('confirmationName') as FormControl;
  }

  public get adminPassphraseStatus(): FieldStatus {
    if (this.passphraseVerification === 'checking') {
      return 'pending';
    }
    if (this.passphraseVerification === 'rejected') {
      return 'invalid';
    }
    if (!this.hasValue(this.adminPassphraseControl)) {
      return 'none';
    }
    return this.adminPassphraseControl.valid ? 'none' : 'invalid';
  }

  public get adminPassphraseStatusMessage(): string {
    if (this.passphraseVerification === 'checking') {
      return 'Checking admin passphrase';
    }
    if (this.passphraseVerification === 'rejected') {
      return 'Incorrect admin passphrase';
    }
    if (this.adminPassphraseControl.valid) {
      return 'Enter the admin passphrase';
    }
    return this.fieldErrorMessage(this.adminPassphraseControl, 'Admin passphrase');
  }

  public get newNameStatus(): FieldStatus {
    return this.fieldStatus(this.newNameControl);
  }

  public get newNameStatusMessage(): string {
    if (this.newNameControl.valid) {
      return 'Group name looks good';
    }
    if (this.newNameControl.hasError('required')) {
      return 'Group name is required';
    }
    if (this.newNameControl.hasError('blank')) {
      return 'Group name cannot be blank';
    }
    if (this.newNameControl.hasError('maxlength')) {
      return 'Group name must be 50 characters or fewer';
    }
    if (this.newNameControl.hasError('pattern')) {
      return 'Use letters, numbers, hyphens, or underscores';
    }
    return '';
  }

  public get newPasswordStatus(): FieldStatus {
    return this.fieldStatus(this.newPasswordControl);
  }

  public get newPasswordStatusMessage(): string {
    return this.newPasswordControl.valid
      ? 'Password meets the requirements'
      : this.fieldErrorMessage(this.newPasswordControl, 'Group password');
  }

  public get newAdminPassphraseStatus(): FieldStatus {
    return this.fieldStatus(this.newAdminPassphraseControl);
  }

  public get newAdminPassphraseStatusMessage(): string {
    return this.newAdminPassphraseControl.valid
      ? 'Passphrase meets the requirements'
      : this.fieldErrorMessage(this.newAdminPassphraseControl, 'Admin passphrase');
  }

  public get displayNameStatus(): FieldStatus {
    return this.fieldStatus(this.displayNameControl);
  }

  public get displayNameStatusMessage(): string {
    if (this.displayNameControl.valid) {
      return 'Member name looks good';
    }
    if (this.displayNameControl.hasError('blank')) {
      return 'Member name cannot be blank';
    }
    if (this.displayNameControl.hasError('maxlength')) {
      return 'Member name must be 50 characters or fewer';
    }
    return 'Member name is required';
  }

  public get timeZoneStatus(): FieldStatus {
    return this.fieldStatus(this.timeZoneControl);
  }

  public get timeZoneStatusMessage(): string {
    return this.timeZoneControl.valid ? 'Time zone looks good' : 'Choose a time zone';
  }

  public get confirmationNameStatus(): FieldStatus {
    if (!this.hasValue(this.confirmationNameControl)) {
      return 'none';
    }
    return this.confirmationMatchesGroupName() ? 'valid' : 'invalid';
  }

  public get confirmationNameStatusMessage(): string {
    if (this.confirmationNameControl.hasError('required')
      || this.confirmationNameControl.hasError('blank')) {
      return 'Group name is required';
    }
    if (this.confirmationNameControl.hasError('confirmationMismatch')
      || !this.confirmationMatchesGroupName()) {
      return 'Type the group name exactly';
    }
    return 'Group name matches';
  }

  public isStatusPopoverVisible(field: StatusField): boolean {
    return this.openPopover === field;
  }

  public onStatusPointerEnter(event: PointerEvent, field: StatusField): void {
    if (event.pointerType === 'mouse') {
      this.openPopover = field;
    }
  }

  public onStatusPointerLeave(event: PointerEvent, field: StatusField): void {
    if (event.pointerType === 'mouse' && this.openPopover === field) {
      this.openPopover = null;
    }
  }

  public onStatusPointerUp(event: PointerEvent, field: StatusField): void {
    if (event.pointerType !== 'mouse') {
      this.openPopover = this.openPopover === field ? null : field;
    }
  }

  public chooseMember(): void {
    const groupId = this.authService.groupId();
    if (groupId !== null) {
      this.router.navigate(['/page/select-user', groupId]);
    }
  }

  public lock(): void {
    this.cachedPassphrase = null;
    this.adminPassphraseControl.reset('');
    this.resetPassphraseVerification();
    this.unlocked$.next(false);
    this.deleteConfirmation$.next(false);
    this.openPopover = null;
    this.setStatus('success', 'Admin locked.');
  }

  public unlock(): void {
    if (this.isThrottled()) {
      return;
    }
    const activeMember = this.activeMemberSnapshot;
    if (!this.currentGroupName) {
      this.setStatus('error', 'Unable to identify the current group.');
      return;
    }
    if (!activeMember) {
      this.setStatus('error', 'Choose your member name before opening Admin.');
      return;
    }
    if (this.unlockForm.invalid) {
      this.unlockForm.markAllAsTouched();
      return;
    }

    const adminPassphrase = String(this.unlockForm.value.adminPassphrase ?? '');
    this.passphraseVerification = 'checking';
    this.setBusy(true);
    this.setStatus(null);
    this.openPopover = null;

    this.groupService.verifyAdmin(this.currentGroupName, {
      adminPassphrase,
      actorMemberId: activeMember.id
    }).subscribe({
      next: () => {
        this.cachedPassphrase = adminPassphrase;
        this.passphraseVerification = 'idle';
        this.adminPassphraseControl.reset('');
        this.unlocked$.next(true);
        this.setBusy(false);
        this.setStatus('success', 'Admin unlocked.');
      },
      error: (error: unknown) => {
        this.setBusy(false);
        if (error instanceof AdminThrottledError) {
          this.passphraseVerification = 'idle';
          this.beginThrottle(error.retryAfterSeconds);
          this.setStatus(null);
          return;
        }
        if (error instanceof HttpErrorResponse && error.status === 403) {
          this.markPassphraseRejected();
        } else {
          this.passphraseVerification = 'idle';
        }
        this.setStatus('error', this.errorMessage(error, 'Unable to unlock admin.'));
      }
    });
  }

  public renameGroup(): void {
    if (this.isThrottled()) {
      return;
    }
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
    this.openPopover = null;

    this.groupService.renameGroup(this.currentGroupName, {...request, newName}).subscribe({
      next: response => {
        this.authService.adoptSession(response);
        this.currentGroupName = response.groupName;
        this.renameForm.reset();
        this.confirmationNameControl.updateValueAndValidity({emitEvent: false});
        this.reloadRoster();
        this.setBusy(false);
        this.setStatus('success', 'Group renamed.');
      },
      error: (error: unknown) => {
        this.handleMutationError(error, 'Unable to rename the group.');
      }
    });
  }

  public changeGroupPassword(): void {
    if (this.isThrottled()) {
      return;
    }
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
    this.openPopover = null;

    this.groupService.changeGroupPassword(this.currentGroupName, {...request, newPassword}).subscribe({
      next: response => {
        this.authService.adoptSession(response);
        this.passwordForm.reset();
        this.setBusy(false);
        this.setStatus('success', 'Group password changed.');
      },
      error: (error: unknown) => {
        this.handleMutationError(error, 'Unable to change the group password.');
      }
    });
  }

  public changeAdminPassphrase(): void {
    if (this.isThrottled()) {
      return;
    }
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
    this.openPopover = null;

    this.groupService.changeAdminPassphrase(this.currentGroupName, {...request, newAdminPassphrase}).subscribe({
      next: response => {
        this.authService.adoptSession(response);
        this.cachedPassphrase = null;
        this.adminPassphraseForm.reset();
        this.adminPassphraseControl.reset('');
        this.unlocked$.next(false);
        this.deleteConfirmation$.next(false);
        this.setBusy(false);
        this.setStatus('success', 'Admin passphrase changed. Unlock again with the new passphrase.');
      },
      error: (error: unknown) => {
        this.handleMutationError(error, 'Unable to change the admin passphrase.');
      }
    });
  }

  public addMember(): void {
    if (this.isThrottled()) {
      return;
    }
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.addMemberForm.invalid) {
      this.addMemberForm.markAllAsTouched();
      return;
    }

    const displayName = String(this.addMemberForm.value.displayName ?? '').trim();
    const timeZone = String(this.addMemberForm.value.timeZone ?? '');
    this.setBusy(true);
    this.setStatus(null);
    this.openPopover = null;

    this.groupService.addMemberAsAdmin(this.currentGroupName, {...request, displayName, timeZone}).subscribe({
      next: () => {
        this.addMemberForm.reset({displayName: '', timeZone: browserTimeZone()});
        this.reloadRoster();
        this.setBusy(false);
        this.setStatus('success', 'Member added.');
      },
      error: (error: unknown) => {
        this.handleMutationError(error, 'Unable to add the member.');
      }
    });
  }

  public removeMember(member: GroupMember): void {
    if (this.isThrottled()) {
      return;
    }
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName || member.id === request.actorMemberId) {
      return;
    }

    this.setBusy(true);
    this.setStatus(null);
    this.openPopover = null;

    this.groupService.removeMemberAsAdmin(this.currentGroupName, member.id, request).subscribe({
      next: () => {
        this.reloadRoster();
        this.setBusy(false);
        this.setStatus('success', 'Member removed.');
      },
      error: (error: unknown) => {
        this.handleMutationError(error, 'Unable to remove the member.');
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
    this.openPopover = null;
  }

  public deleteGroup(): void {
    if (this.isThrottled()) {
      return;
    }
    const request = this.currentAdminRequest();
    if (!request || !this.currentGroupName) {
      return;
    }
    if (this.deleteForm.invalid) {
      this.deleteForm.markAllAsTouched();
      return;
    }

    this.setBusy(true);
    this.setStatus(null);
    this.openPopover = null;

    this.groupService.deleteGroupAsAdmin(this.currentGroupName, request).subscribe({
      next: () => {
        this.cachedPassphrase = null;
        this.unlocked$.next(false);
        this.deleteConfirmation$.next(false);
        this.authService.logout();
        this.memberSessionService.clearActiveMember();
        this.router.navigate(['']);
      },
      error: (error: unknown) => {
        this.handleMutationError(error, 'Unable to delete the group.');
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

  private applyActiveMember(activeMember: ActiveMember | null): void {
    this.activeMemberSnapshot = activeMember;
    if (activeMember !== null) {
      return;
    }

    const wasUnlocked = this.unlocked$.value;
    this.cachedPassphrase = null;
    this.passphraseVerification = 'idle';
    if (this.deleteConfirmation$.value) {
      this.deleteConfirmation$.next(false);
    }
    if (wasUnlocked) {
      this.unlocked$.next(false);
      this.setStatus('error', 'Choose your member name before managing the group.');
    }
  }

  private resolveActiveMember(roster: RosterState,
                               sessionMember: ActiveMember | null): ActiveMember | null {
    if (sessionMember === null) {
      return null;
    }
    if (roster.loading || roster.failed) {
      return sessionMember;
    }
    return roster.members.some(member => member.id === sessionMember.id
      && member.groupId === sessionMember.groupId)
      ? sessionMember
      : null;
  }

  private resetPassphraseVerification(): void {
    this.passphraseVerification = 'idle';
    const errors = this.adminPassphraseControl.errors;
    if (!errors || !errors['incorrectPassphrase']) {
      return;
    }

    const remainingErrors = {...errors};
    delete remainingErrors['incorrectPassphrase'];
    this.adminPassphraseControl.setErrors(
      Object.keys(remainingErrors).length > 0 ? remainingErrors : null,
      {emitEvent: false}
    );
  }

  private markPassphraseRejected(): void {
    this.passphraseVerification = 'rejected';
    this.adminPassphraseControl.setErrors({
      ...(this.adminPassphraseControl.errors ?? {}),
      incorrectPassphrase: true
    });
  }

  private currentAdminRequest(): AdminActionRequest | null {
    if (this.cachedPassphrase === null) {
      this.setStatus('error', 'Unlock admin before making changes.');
      return null;
    }
    const activeMember = this.activeMemberSnapshot;
    if (activeMember === null) {
      this.setStatus('error', 'Choose your member name before making changes.');
      return null;
    }
    return {adminPassphrase: this.cachedPassphrase, actorMemberId: activeMember.id};
  }

  private setBusy(busy: boolean): void {
    this.busy$.next(busy);
  }

  private handleMutationError(error: unknown, fallback: string): void {
    this.setBusy(false);
    if (error instanceof AdminThrottledError) {
      this.beginThrottle(error.retryAfterSeconds);
      this.setStatus(null);
      return;
    }
    this.setStatus('error', this.errorMessage(error, fallback));
  }

  private beginThrottle(retryAfterSeconds: number): void {
    this.throttleDeadline$.next({until: Date.now() + retryAfterSeconds * 1000});
  }

  private isThrottled(): boolean {
    const state = this.throttleDeadline$.value;
    return state !== null && Date.now() < state.until;
  }

  private formatRetryAfter(seconds: number): string {
    if (seconds >= 60) {
      const minutes = Math.ceil(seconds / 60);
      return minutes === 1 ? '1 minute' : `${minutes} minutes`;
    }
    return seconds === 1 ? '1 second' : `${seconds} seconds`;
  }

  private setStatus(tone: 'success' | 'error' | null, message = ''): void {
    this.status$.next(tone ? {tone, message} : null);
  }

  private fieldStatus(control: FormControl): FieldStatus {
    if (!this.hasValue(control)) {
      return 'none';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  private hasValue(control: FormControl): boolean {
    return typeof control.value === 'string' && control.value.length > 0;
  }

  private fieldErrorMessage(control: FormControl, label: string): string {
    if (control.hasError('required')) {
      return `${label} is required`;
    }
    if (control.hasError('blank')) {
      return `${label} cannot be blank`;
    }
    if (control.hasError('passwordMinLength')) {
      return `${label} must be at least 8 characters`;
    }
    if (control.hasError('passwordLetter')) {
      return `${label} must include a letter`;
    }
    if (control.hasError('passwordNumber')) {
      return `${label} must include a number`;
    }
    if (control.hasError('maxBytes')) {
      return `${label} is too long (max 72 bytes)`;
    }
    return '';
  }

  private confirmationMatchesGroupName(): boolean {
    return typeof this.confirmationNameControl.value === 'string'
      && this.confirmationNameControl.value === this.currentGroupName;
  }

  private errorMessage(error: unknown, fallback: string): string {
    if (!(error instanceof HttpErrorResponse)) {
      return fallback;
    }
    if (error.status === 403) {
      return 'Incorrect admin passphrase.';
    }
    if (error.status < 500 && typeof error.error === 'string' && error.error.trim().length > 0) {
      return error.error;
    }
    return fallback;
  }
}
