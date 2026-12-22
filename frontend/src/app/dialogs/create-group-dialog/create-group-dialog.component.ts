import {Component, DestroyRef, HostListener, OnInit} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormBuilder, FormControl, FormGroup, FormGroupDirective, NgForm, Validators} from '@angular/forms';
import {ErrorStateMatcher} from '@angular/material/core';
import {HttpClient, HttpErrorResponse} from '@angular/common/http';
import {Router} from '@angular/router';
import {MatDialogRef} from '@angular/material/dialog';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {GroupDetail} from '../../models/groups/group.models';
import {TIME_ZONES, browserTimeZone} from '../../utilities/timezones';
import {
  confirmationMatches,
  groupNameAvailable,
  maxBytes,
  nonBlank,
  passphraseDiffersFrom,
  passwordContainsLetter,
  passwordContainsNumber,
  passwordMinLength
} from '../../utilities/validators';

const GROUP_NAME_PATTERN = /^[a-zA-Z0-9_-]+$/;
const SECRET_MAX_BYTES = 72;

type StatusField = 'groupName' | 'groupPassword' | 'adminPassphrase'
  | 'confirmGroupPassword' | 'confirmAdminPassphrase' | 'yourName';
type FieldStatus = 'none' | 'pending' | 'valid' | 'invalid';

class ShowOnDirtyErrorStateMatcher implements ErrorStateMatcher {
  public isErrorState(control: FormControl | null, form: FormGroupDirective | NgForm | null): boolean {
    return !!control && control.invalid && (control.dirty || control.touched || !!form?.submitted);
  }
}

@Component({
  selector: 'app-create-group-dialog',
  templateUrl: './create-group-dialog.component.html',
  styleUrls: ['./create-group-dialog.component.scss']
})
export class CreateGroupDialogComponent implements OnInit {

  public readonly stepCount = 4;
  public currentStep = 0;
  public groupForm: FormGroup;
  public submitting = false;
  public createError: string | null = null;
  public createdGroup: GroupDetail | null = null;
  public openPopover: StatusField | null = null;
  public isTouchOnly = false;
  public showInlineErrors = false;
  public readonly errorStateMatcher = new ShowOnDirtyErrorStateMatcher();
  public readonly timeZones = TIME_ZONES;
  private popoverCloseTimer: ReturnType<typeof setTimeout> | null = null;
  private touchOnlyMedia: MediaQueryList | null = null;
  private inlineErrorMedia: MediaQueryList | null = null;

  public constructor(
    private dialogRef: MatDialogRef<CreateGroupDialogComponent>,
    private formBuilder: FormBuilder,
    private http: HttpClient,
    private groupService: GroupService,
    private authService: AuthService,
    private router: Router,
    private destroyRef: DestroyRef
  ) {
  }

  public ngOnInit() {
    this.groupForm = this.formBuilder.group({
      groupName: [
        null,
        [Validators.required, Validators.maxLength(50), Validators.pattern(GROUP_NAME_PATTERN)],
        [groupNameAvailable(this.http)]
      ],
      groupPassword: [
        null,
        [
          Validators.required,
          passwordMinLength(8),
          passwordContainsLetter(),
          passwordContainsNumber(),
          maxBytes(SECRET_MAX_BYTES)
        ]
      ],
      adminPassphrase: [
        null,
        [
          Validators.required,
          passwordMinLength(8),
          passwordContainsLetter(),
          passwordContainsNumber(),
          maxBytes(SECRET_MAX_BYTES)
        ]
      ],
      confirmGroupPassword: [null, [Validators.required]],
      confirmAdminPassphrase: [null, [Validators.required]],
      yourName: [
        null,
        [Validators.required, nonBlank(), Validators.maxLength(50)]
      ],
      timeZone: [browserTimeZone(), [Validators.required]]
    }, {
      validators: [
        passphraseDiffersFrom('groupPassword'),
        confirmationMatches('groupPassword', 'confirmGroupPassword', 'passwordConfirmationMismatch'),
        confirmationMatches('adminPassphrase', 'confirmAdminPassphrase', 'passphraseConfirmationMismatch')
      ]
    });

    this.groupForm.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        this.createError = null;
        this.openPopover = null;
      });

    this.setupResponsiveFlags();

    this.destroyRef.onDestroy(() => this.cancelPopoverClose());
  }

  private setupResponsiveFlags(): void {
    if (typeof window === 'undefined') {
      return;
    }

    this.touchOnlyMedia = window.matchMedia('(hover: none)');
    this.inlineErrorMedia = window.matchMedia('(hover: hover), (min-height: 640px)');

    const sync = (): void => {
      this.isTouchOnly = this.touchOnlyMedia?.matches ?? false;
      this.showInlineErrors = this.inlineErrorMedia?.matches ?? false;
    };

    sync();
    this.touchOnlyMedia.addEventListener('change', sync);
    this.inlineErrorMedia.addEventListener('change', sync);

    this.destroyRef.onDestroy(() => {
      this.touchOnlyMedia?.removeEventListener('change', sync);
      this.inlineErrorMedia?.removeEventListener('change', sync);
    });
  }

  public get groupNameControl(): FormControl {
    return this.groupForm.get('groupName') as FormControl;
  }

  public get groupPasswordControl(): FormControl {
    return this.groupForm.get('groupPassword') as FormControl;
  }

  public get adminPassphraseControl(): FormControl {
    return this.groupForm.get('adminPassphrase') as FormControl;
  }

  public get confirmGroupPasswordControl(): FormControl {
    return this.groupForm.get('confirmGroupPassword') as FormControl;
  }

  public get confirmAdminPassphraseControl(): FormControl {
    return this.groupForm.get('confirmAdminPassphrase') as FormControl;
  }

  public get yourNameControl(): FormControl {
    return this.groupForm.get('yourName') as FormControl;
  }

  public get timeZoneControl(): FormControl {
    return this.groupForm.get('timeZone') as FormControl;
  }

  public get canSubmit(): boolean {
    return !this.submitting && this.groupForm.valid && this.createdGroup === null;
  }

  public get showPassphraseHint(): boolean {
    return !(this.showInlineErrors && this.groupForm.hasError('passphraseMatchesPassword'));
  }

  public get canAdvance(): boolean {
    switch (this.currentStep) {
      case 0:
        return this.groupNameControl.valid;
      case 1:
        return this.groupPasswordControl.valid
          && this.adminPassphraseControl.valid
          && !this.groupForm.hasError('passphraseMatchesPassword');
      case 2:
        return this.confirmGroupPasswordControl.valid
          && this.confirmAdminPassphraseControl.valid
          && !this.groupForm.hasError('passwordConfirmationMismatch')
          && !this.groupForm.hasError('passphraseConfirmationMismatch');
      case 3:
        return this.canSubmit;
      default:
        return false;
    }
  }

  public nextClicked(): void {
    if (!this.canAdvance || this.currentStep >= this.stepCount - 1) {
      return;
    }
    this.openPopover = null;
    this.currentStep += 1;
  }

  public backClicked(): void {
    if (this.currentStep <= 0) {
      return;
    }
    this.openPopover = null;
    this.currentStep -= 1;

    if (this.currentStep === 0) {
      // The name input is re-created on this step; start the availability check now so the
      // control is already pending when the step renders (avoids a mid-render status flip).
      this.groupNameControl.updateValueAndValidity({emitEvent: false});
    }
  }

  public get groupNameStatus(): FieldStatus {
    const control = this.groupNameControl;

    if (!this.hasValue(control)) {
      return 'none';
    }
    if (control.pending) {
      return 'pending';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get groupNameStatusMessage(): string {
    const control = this.groupNameControl;
    if (control.pending) {
      return 'Checking group name…';
    }
    if (control.hasError('maxlength')) {
      return 'Group name must be 50 characters or fewer';
    }
    if (control.hasError('pattern')) {
      return 'Use letters, numbers, hyphens, or underscores';
    }
    if (control.hasError('groupNameTaken')) {
      return 'That group name is already taken';
    }
    if (control.hasError('checkFailed')) {
      return 'Could not verify the group name. Tap to retry.';
    }
    if (control.valid) {
      return 'Group name is available';
    }
    return '';
  }

  public get passwordStatus(): FieldStatus {
    const control = this.groupPasswordControl;
    if (!this.hasValue(control)) {
      return 'none';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get passwordStatusMessage(): string {
    return this.groupPasswordControl.valid
      ? 'Password meets the requirements'
      : this.fieldErrorMessage(this.groupPasswordControl, 'Password');
  }

  public get passphraseStatus(): FieldStatus {
    const control = this.adminPassphraseControl;
    if (!this.hasValue(control)) {
      return 'none';
    }
    if (this.groupForm.hasError('passphraseMatchesPassword')) {
      return 'invalid';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get passphraseStatusMessage(): string {
    if (this.groupForm.hasError('passphraseMatchesPassword')) {
      return 'Admin passphrase must be different from the group password';
    }
    return this.adminPassphraseControl.valid
      ? 'Admin passphrase meets the requirements'
      : this.fieldErrorMessage(this.adminPassphraseControl, 'Admin passphrase');
  }

  public get confirmPasswordStatus(): FieldStatus {
    const control = this.confirmGroupPasswordControl;
    if (!this.hasValue(control)) {
      return 'none';
    }
    if (this.groupForm.hasError('passwordConfirmationMismatch')) {
      return 'invalid';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get confirmPasswordStatusMessage(): string {
    if (this.groupForm.hasError('passwordConfirmationMismatch')
      || !this.confirmGroupPasswordControl.valid) {
      return 'Passwords do not match';
    }
    return 'Passwords match';
  }

  public get confirmPassphraseStatus(): FieldStatus {
    const control = this.confirmAdminPassphraseControl;
    if (!this.hasValue(control)) {
      return 'none';
    }
    if (this.groupForm.hasError('passphraseConfirmationMismatch')) {
      return 'invalid';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get confirmPassphraseStatusMessage(): string {
    if (this.groupForm.hasError('passphraseConfirmationMismatch')
      || !this.confirmAdminPassphraseControl.valid) {
      return 'Admin passphrases do not match';
    }
    return 'Admin passphrases match';
  }

  public get yourNameStatus(): FieldStatus {
    const control = this.yourNameControl;
    if (!this.hasValue(control)) {
      return 'none';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get yourNameStatusMessage(): string {
    if (this.yourNameControl.valid) {
      return 'Looks good';
    }
    if (this.yourNameControl.hasError('blank')) {
      return 'Name cannot be blank';
    }
    if (this.yourNameControl.hasError('maxlength')) {
      return 'Name must be 50 characters or fewer';
    }
    return 'Name is required';
  }

  public isStatusPopoverVisible(field: StatusField): boolean {
    return this.activeStatusField === field;
  }

  private get activeStatusField(): StatusField | null {
    if (this.openPopover !== null) {
      return this.openPopover;
    }
    if (this.showInlineErrors || !this.isTouchOnly) {
      return null;
    }

    if (this.groupNameStatus === 'invalid' || this.groupNameStatus === 'pending') {
      return 'groupName';
    }
    if (this.passwordStatus === 'invalid') {
      return 'groupPassword';
    }
    if (this.passphraseStatus === 'invalid') {
      return 'adminPassphrase';
    }
    if (this.confirmPasswordStatus === 'invalid') {
      return 'confirmGroupPassword';
    }
    if (this.confirmPassphraseStatus === 'invalid') {
      return 'confirmAdminPassphrase';
    }
    if (this.yourNameStatus === 'invalid') {
      return 'yourName';
    }
    return null;
  }

  public get statusAnnouncement(): string {
    switch (this.activeStatusField) {
      case 'groupName':
        return this.groupNameStatusMessage;
      case 'groupPassword':
        return this.passwordStatusMessage;
      case 'adminPassphrase':
        return this.passphraseStatusMessage;
      case 'confirmGroupPassword':
        return this.confirmPasswordStatusMessage;
      case 'confirmAdminPassphrase':
        return this.confirmPassphraseStatusMessage;
      case 'yourName':
        return this.yourNameStatusMessage;
      default:
        return '';
    }
  }

  public onStatusPointerEnter(event: Event, field: StatusField): void {
    if ((event as PointerEvent).pointerType !== 'mouse') {
      return;
    }
    this.cancelPopoverClose();
    this.openPopover = field;
  }

  public onStatusPointerLeave(event: Event, field: StatusField): void {
    if ((event as PointerEvent).pointerType !== 'mouse') {
      return;
    }
    this.schedulePopoverClose(field);
  }

  public onStatusPointerUp(event: Event, field: StatusField): void {
    if ((event as PointerEvent).pointerType === 'mouse') {
      return;
    }
    this.openPopover = this.openPopover === field ? null : field;
  }

  public onPopoverPointerEnter(event: Event): void {
    if ((event as PointerEvent).pointerType === 'mouse') {
      this.cancelPopoverClose();
    }
  }

  public onPopoverPointerLeave(event: Event, field: StatusField): void {
    if ((event as PointerEvent).pointerType === 'mouse') {
      this.schedulePopoverClose(field);
    }
  }

  @HostListener('document:click', ['$event'])
  public onDocumentClick(event: Event): void {
    const target = event.target as HTMLElement | null;
    if (target?.closest('[data-status-popover]')) {
      return;
    }
    this.cancelPopoverClose();
    this.openPopover = null;
  }

  private schedulePopoverClose(field: StatusField): void {
    this.cancelPopoverClose();
    this.popoverCloseTimer = setTimeout(() => {
      this.popoverCloseTimer = null;
      if (this.openPopover === field) {
        this.openPopover = null;
      }
    }, 250);
  }

  private cancelPopoverClose(): void {
    if (this.popoverCloseTimer !== null) {
      clearTimeout(this.popoverCloseTimer);
      this.popoverCloseTimer = null;
    }
  }

  private hasValue(control: FormControl): boolean {
    return typeof control.value === 'string' && control.value.length > 0;
  }

  private fieldErrorMessage(control: FormControl, label: string): string {
    if (control.hasError('required')) {
      return `${label} is required`;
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

  public retryGroupNameCheck(): void {
    const popoverWasActive = this.isStatusPopoverVisible('groupName');
    this.cancelPopoverClose();
    if (popoverWasActive) {
      this.openPopover = 'groupName';
    }
    this.groupNameControl.updateValueAndValidity();
  }

  public closeDialogClicked(): void {
    this.dialogRef.close();
  }

  public continueClicked(): void {
    if (!this.canSubmit) {
      return;
    }

    this.submitting = true;
    this.createError = null;

    const name = this.trimmedValue(this.groupNameControl);
    const password = this.groupPasswordControl.value;
    const adminPassphrase = this.adminPassphraseControl.value;
    const displayName = this.trimmedValue(this.yourNameControl);
    const timeZone = String(this.timeZoneControl.value ?? '');
    const members = [{displayName, timeZone}];

    this.groupService.createGroup({name, password, adminPassphrase, members}).subscribe({
      next: (created: GroupDetail) => {
        this.createdGroup = created;

        this.authService.login(created.name, password).subscribe({
          next: (response) => {
            this.submitting = false;
            this.dialogRef.close();
            this.router.navigate(['page/select-user', response.groupId]);
          },
          error: () => {
            this.submitting = false;
            this.createError = 'Your group was created, but we couldn\'t sign you in. '
              + 'Use \'Enter Group Name\' with your group name and password.';
          }
        });
      },
      error: (error: HttpErrorResponse) => {
        this.submitting = false;
        this.createError = (error.status === 400 || error.status === 409)
          && typeof error.error === 'string'
          && error.error.trim().length > 0
          ? error.error
          : 'Something went wrong. Please try again.';

        if (error.status === 409) {
          // The name was taken between the availability check and submit. Return to the name step
          // and re-check so the field's status icon agrees with the inline conflict message. Start
          // the check before the step renders so the control is pending during that render.
          this.currentStep = 0;
          this.groupNameControl.updateValueAndValidity({emitEvent: false});
        }
      }
    });
  }

  private trimmedValue(control: FormControl): string {
    return typeof control.value === 'string' ? control.value.trim() : '';
  }
}
