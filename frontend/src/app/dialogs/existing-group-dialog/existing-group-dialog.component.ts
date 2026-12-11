import {Component, DestroyRef, HostListener, OnInit} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormBuilder, FormControl, FormGroup, FormGroupDirective, NgForm, Validators} from '@angular/forms';
import {MatDialogRef} from '@angular/material/dialog';
import {ErrorStateMatcher} from '@angular/material/core';
import {HttpClient, HttpErrorResponse} from '@angular/common/http';
import {Router} from '@angular/router';
import {AuthService, LoginThrottledError} from '../../services/auth.service';
import {BehaviorSubject, Observable, map, of, switchMap, takeWhile, timer} from 'rxjs';
import {
  groupExistsValidator,
  passwordContainsLetter,
  passwordContainsNumber,
  passwordMinLength
} from '../../utilities/validators';

const DEFAULT_THROTTLE_SECONDS = 180;

interface ThrottleConfig {
  until: number;
  showCountdown: boolean;
}

class ShowOnDirtyErrorStateMatcher implements ErrorStateMatcher {
  public isErrorState(control: FormControl | null, form: FormGroupDirective | NgForm | null): boolean {
    return !!control && control.invalid && (control.dirty || control.touched || !!form?.submitted);
  }
}

@Component({
  selector: 'app-existing-group-dialog',
  templateUrl: './existing-group-dialog.component.html',
  styleUrls: ['./existing-group-dialog.component.scss']
})
export class ExistingGroupDialogComponent implements OnInit {

  public groupForm: FormGroup;
  public submitting = false;
  public loginError: string | null = null;
  public openPopover: 'groupName' | 'password' | null = null;
  public isTouchOnly = false;
  public showInlineErrors = false;
  public readonly errorStateMatcher = new ShowOnDirtyErrorStateMatcher();
  private readonly throttleDeadline$ = new BehaviorSubject<ThrottleConfig | null>(null);
  public readonly throttleMessage$: Observable<string | null> = this.throttleDeadline$.pipe(
    switchMap((config: ThrottleConfig | null) => {
      if (config === null) {
        return of(null);
      }
      return timer(0, 1000).pipe(
        map(() => Math.max(0, Math.ceil((config.until - Date.now()) / 1000))),
        takeWhile((remaining: number) => remaining > 0, true),
        map((remaining: number) => {
          if (remaining <= 0) {
            return null;
          }
          return config.showCountdown
            ? `Too many failed attempts. Try again in ${this.formatRetryAfter(remaining)}.`
            : 'Too many failed attempts. Try again in a few minutes.';
        })
      );
    })
  );
  private popoverCloseTimer: ReturnType<typeof setTimeout> | null = null;
  private touchOnlyMedia: MediaQueryList | null = null;
  private inlineErrorMedia: MediaQueryList | null = null;

  public constructor(
    private dialogRef: MatDialogRef<ExistingGroupDialogComponent>,
    private formBuilder: FormBuilder,
    private http: HttpClient,
    private authService: AuthService,
    private router: Router,
    private destroyRef: DestroyRef
  ) {
  }

  public ngOnInit() {
    this.groupForm = this.formBuilder.group({
      groupName: [
        null,
        [Validators.required, Validators.maxLength(50), Validators.pattern(/^[a-zA-Z0-9_-]+$/)],
        [groupExistsValidator(this.http)]
      ],
      groupPassword: [
        {value: null, disabled: true},
        [Validators.required, passwordMinLength(8), passwordContainsLetter(), passwordContainsNumber()]
      ]
    });

    this.groupNameControl.statusChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((status: string) => {
        this.togglePassword(status);
      });

    this.groupForm.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        this.loginError = null;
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

  public get canSubmit(): boolean {
    return !this.submitting
      && this.groupForm.valid
      && this.groupPasswordControl.enabled
      && !this.isThrottled();
  }

  private isThrottled(): boolean {
    const config = this.throttleDeadline$.value;
    return config !== null && Date.now() < config.until;
  }

  public get groupNameStatus(): 'none' | 'pending' | 'valid' | 'invalid' {
    const value = this.groupNameControl.value;
    const hasValue = typeof value === 'string' && value.length > 0;

    if (!hasValue) {
      return 'none';
    }
    if (this.groupNameControl.pending) {
      return 'pending';
    }
    return this.groupNameControl.valid ? 'valid' : 'invalid';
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
    if (control.hasError('groupNotFound')) {
      return 'No group found with that name';
    }
    if (control.hasError('checkFailed')) {
      return 'Could not verify the group name. Tap to retry.';
    }
    if (control.valid) {
      return 'Group found';
    }
    return '';
  }

  public isStatusPopoverVisible(field: 'groupName' | 'password'): boolean {
    return this.activeStatusField === field;
  }

  private get activeStatusField(): 'groupName' | 'password' | null {
    if (this.openPopover !== null) {
      return this.openPopover;
    }
    if (this.showInlineErrors || !this.isTouchOnly) {
      return null;
    }

    const groupNameStatus = this.groupNameStatus;
    if (groupNameStatus === 'invalid' || groupNameStatus === 'pending') {
      return 'groupName';
    }
    if (this.passwordStatus === 'invalid') {
      return 'password';
    }
    return null;
  }

  public get statusAnnouncement(): string {
    const active = this.activeStatusField;
    if (active === 'groupName') {
      return this.groupNameStatusMessage;
    }
    if (active === 'password') {
      return this.passwordStatusMessage;
    }
    return '';
  }

  public onStatusPointerEnter(event: Event, field: 'groupName' | 'password'): void {
    if ((event as PointerEvent).pointerType !== 'mouse') {
      return;
    }
    this.cancelPopoverClose();
    this.openPopover = field;
  }

  public onStatusPointerLeave(event: Event, field: 'groupName' | 'password'): void {
    if ((event as PointerEvent).pointerType !== 'mouse') {
      return;
    }
    this.schedulePopoverClose(field);
  }

  public onStatusPointerUp(event: Event, field: 'groupName' | 'password'): void {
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

  public onPopoverPointerLeave(event: Event, field: 'groupName' | 'password'): void {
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

  private schedulePopoverClose(field: 'groupName' | 'password'): void {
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

  public get passwordErrorMessage(): string {
    const password = this.groupPasswordControl;
    if (password.hasError('required')) {
      return 'Password is required';
    }
    if (password.hasError('passwordMinLength')) {
      return 'Password must be at least 8 characters';
    }
    if (password.hasError('passwordLetter')) {
      return 'Password must include a letter';
    }
    if (password.hasError('passwordNumber')) {
      return 'Password must include a number';
    }
    return '';
  }

  public get passwordStatus(): 'none' | 'valid' | 'invalid' {
    const control = this.groupPasswordControl;

    if (!control.enabled) {
      return 'none';
    }
    const value = control.value;
    const hasValue = typeof value === 'string' && value.length > 0;
    if (!hasValue) {
      return 'none';
    }
    return control.valid ? 'valid' : 'invalid';
  }

  public get passwordStatusMessage(): string {
    return this.groupPasswordControl.valid
      ? 'Password meets the requirements'
      : this.passwordErrorMessage;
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
    this.loginError = null;

    const groupName = this.groupNameControl.value;
    const password = this.groupPasswordControl.value;

    this.authService.login(groupName, password).subscribe({
      next: (response) => {
        this.submitting = false;
        this.dialogRef.close();
        this.router.navigate(['page/select-user', response.groupId]);
      },
      error: (error: unknown) => {
        this.submitting = false;
        if (error instanceof LoginThrottledError) {
          const seconds = error.retryAfterSeconds ?? DEFAULT_THROTTLE_SECONDS;
          this.loginError = null;
          this.throttleDeadline$.next({
            until: Date.now() + seconds * 1000,
            showCountdown: error.retryAfterSeconds !== null
          });
          return;
        }
        this.loginError = this.loginErrorMessage(error);
      }
    });
  }

  private loginErrorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse && error.status === 401) {
      return 'Invalid group name or password';
    }

    return 'Something went wrong. Please try again.';
  }

  private formatRetryAfter(seconds: number): string {
    if (seconds >= 60) {
      const minutes = Math.ceil(seconds / 60);
      return minutes === 1 ? '1 minute' : `${minutes} minutes`;
    }
    return seconds === 1 ? '1 second' : `${seconds} seconds`;
  }

  private togglePassword(status: string): void {
    const password = this.groupPasswordControl;

    if (status === 'VALID') {
      password.enable({emitEvent: false});
      return;
    }

    password.disable({emitEvent: false});
    password.reset();
  }
}
