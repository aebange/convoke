import {ComponentFixture, fakeAsync, TestBed, tick} from '@angular/core/testing';
import {ReactiveFormsModule} from '@angular/forms';
import {HttpTestingController, HttpClientTestingModule} from '@angular/common/http/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatInputModule} from '@angular/material/input';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {MatSelectModule} from '@angular/material/select';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {By} from '@angular/platform-browser';
import {Router} from '@angular/router';
import {CreateGroupDialogComponent} from './create-group-dialog.component';
import {environment} from '../../../environments/environment';
import {GroupDetail} from '../../models/groups/group.models';
import {browserTimeZone} from '../../utilities/timezones';

const NAME_CHECK_DEBOUNCE_MS = 400;

describe('CreateGroupDialogComponent', () => {
  let fixture: ComponentFixture<CreateGroupDialogComponent>;
  let component: CreateGroupDialogComponent;
  let dialogRef: jasmine.SpyObj<MatDialogRef<CreateGroupDialogComponent>>;
  let router: jasmine.SpyObj<Router>;
  let httpMock: HttpTestingController;

  const createUrl = `${environment.baseUrl}/api/groups/create`;
  const loginUrl = `${environment.baseUrl}/api/auth/login`;
  const checkNameUrl = `${environment.baseUrl}/api/groups/check-name`;

  const createdGroup = (): GroupDetail => ({
    id: 42,
    name: 'MIKES-FRIENDS',
    createdAt: '2026-12-01T00:00:00',
    members: [
      {id: 43, groupId: 42, displayName: 'Mike', avatar: 'default', timeZone: 'UTC', createdAt: '2026-12-01T00:00:00'}
    ]
  });

  const loginResponse = () => ({
    token: 'header.payload.signature',
    groupId: 42,
    groupName: 'MIKES-FRIENDS'
  });

  beforeEach(() => {
    localStorage.removeItem('convoke.jwt');
    dialogRef = jasmine.createSpyObj<MatDialogRef<CreateGroupDialogComponent>>('MatDialogRef', ['close']);
    router = jasmine.createSpyObj<Router>('Router', ['navigate']);

    TestBed.configureTestingModule({
      declarations: [CreateGroupDialogComponent],
      imports: [
        ReactiveFormsModule,
        MatFormFieldModule,
        MatInputModule,
        MatProgressSpinnerModule,
        MatSelectModule,
        HttpClientTestingModule,
        NoopAnimationsModule
      ],
      providers: [
        {provide: MatDialogRef, useValue: dialogRef},
        {provide: Router, useValue: router}
      ]
    });

    fixture = TestBed.createComponent(CreateGroupDialogComponent);
    component = fixture.componentInstance;
    httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.removeItem('convoke.jwt');
  });

  function flushNameCheck(value: string, exists: boolean): void {
    httpMock.match(req => req.url === checkNameUrl).forEach(req => req.flush({
      name: value,
      exists,
      available: !exists,
      message: exists ? 'Taken' : 'Available'
    }));
    tick();
    fixture.detectChanges();
  }

  function resolveNameRecheck(): void {
    // Render the name step while the re-check is pending, then resolve it.
    fixture.detectChanges();
    tick(NAME_CHECK_DEBOUNCE_MS);
    flushNameCheck('MIKES-FRIENDS', true);
  }

  function setGroupName(value: string, exists = false): void {
    component.groupNameControl.setValue(value);
    tick(NAME_CHECK_DEBOUNCE_MS);
    flushNameCheck(value, exists);
  }

  function fillValidForm(): void {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.confirmGroupPasswordControl.setValue('password1');
    component.confirmAdminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue('Mike');
    component.timeZoneControl.setValue('Europe/London');
    fixture.detectChanges();
  }

  function element(selector: string): HTMLElement | null {
    const debugElement = fixture.debugElement.query(By.css(selector));
    return debugElement ? debugElement.nativeElement as HTMLElement : null;
  }

  function submitButton(): HTMLButtonElement {
    return element('[data-testid="create-group-submit"]') as HTMLButtonElement;
  }

  function nextButton(): HTMLButtonElement {
    return element('[data-testid="create-group-next"]') as HTMLButtonElement;
  }

  function indicatorText(): string {
    return element('[data-testid="create-group-step-indicator"]')?.textContent ?? '';
  }

  // ---- Wizard navigation and gating ----

  it('starts on the name step with only the name field and a disabled Continue button', fakeAsync(() => {
    expect(component.currentStep).toBe(0);
    expect(element('input[formControlName="groupName"]')).toBeTruthy();
    expect(element('input[formControlName="groupPassword"]')).toBeNull();
    expect(element('input[formControlName="adminPassphrase"]')).toBeNull();
    expect(element('input[formControlName="confirmGroupPassword"]')).toBeNull();
    expect(element('input[formControlName="confirmAdminPassphrase"]')).toBeNull();
    expect(element('input[formControlName="yourName"]')).toBeNull();
    expect(element('[data-testid="create-group-submit"]')).toBeNull();
    expect(element('[data-testid="create-group-back"]')).toBeNull();
    expect(nextButton().disabled).toBeTrue();
    expect(indicatorText()).toContain('Step 1 of 4');
  }));

  it('blocks advancing until the group name is valid and available', fakeAsync(() => {
    expect(component.canAdvance).toBeFalse();

    component.groupNameControl.setValue('bad name');
    fixture.detectChanges();
    expect(component.canAdvance).toBeFalse();

    component.groupNameControl.setValue('MIKES-FRIENDS');
    tick(NAME_CHECK_DEBOUNCE_MS);
    fixture.detectChanges();
    expect(component.groupNameStatus).toBe('pending');
    expect(component.canAdvance).toBeFalse();

    flushNameCheck('MIKES-FRIENDS', true);
    expect(component.canAdvance).toBeFalse();

    component.groupNameControl.setValue('ANOTHER-NAME');
    tick(NAME_CHECK_DEBOUNCE_MS);
    flushNameCheck('ANOTHER-NAME', false);
    expect(component.canAdvance).toBeTrue();

    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(1);
    expect(element('input[formControlName="groupPassword"]')).toBeTruthy();
    expect(element('input[formControlName="adminPassphrase"]')).toBeTruthy();
  }));

  it('stays invalid until the name, secrets, confirmations and your name are filled', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeFalse();

    component.confirmGroupPasswordControl.setValue('password1');
    component.confirmAdminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue('Mike');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeTrue();

    component.currentStep = 3;
    fixture.detectChanges();
    expect(submitButton().disabled).toBeFalse();
  }));

  it('blocks advancing from the secrets step until both secrets are valid and different', fakeAsync(() => {
    component.currentStep = 1;
    fixture.detectChanges();

    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('password1');
    fixture.detectChanges();
    expect(component.canAdvance).toBeFalse();

    component.adminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();
    expect(component.canAdvance).toBeTrue();

    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(2);
    expect(element('input[formControlName="confirmGroupPassword"]')).toBeTruthy();
    expect(element('input[formControlName="confirmAdminPassphrase"]')).toBeTruthy();
  }));

  it('blocks advancing from the confirmation step until both secrets match', fakeAsync(() => {
    component.currentStep = 2;
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.confirmGroupPasswordControl.setValue('wrong1');
    component.confirmAdminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();

    expect(component.confirmPasswordStatus).toBe('invalid');
    expect(component.confirmPasswordStatusMessage).toBe('Passwords do not match');
    expect(component.canAdvance).toBeFalse();

    component.confirmGroupPasswordControl.setValue('password1');
    fixture.detectChanges();

    expect(component.confirmPasswordStatus).toBe('valid');
    expect(component.canAdvance).toBeTrue();

    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(3);
    expect(element('input[formControlName="yourName"]')).toBeTruthy();
  }));

  it('navigates back and is a no-op on the first step', fakeAsync(() => {
    component.backClicked();
    expect(component.currentStep).toBe(0);

    component.currentStep = 3;
    fixture.detectChanges();
    expect(indicatorText()).toContain('Step 4 of 4');
    expect(element('[data-testid="create-group-back"]')).toBeTruthy();

    component.backClicked();
    fixture.detectChanges();

    expect(component.currentStep).toBe(2);
    expect(indicatorText()).toContain('Step 3 of 4');
  }));

  it('re-checks the name when navigating back to the name step', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(1);

    component.backClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(0);
    expect(component.groupNameStatus).toBe('pending');
    expect(element('input[formControlName="groupName"]')).toBeTruthy();

    tick(NAME_CHECK_DEBOUNCE_MS);
    const requests = httpMock.match(req => req.url === checkNameUrl);
    expect(requests.length).toBe(1);
    requests.forEach(req => req.flush({
      name: 'MIKES-FRIENDS',
      exists: false,
      available: true,
      message: 'Available'
    }));
    tick();
    fixture.detectChanges();

    expect(component.groupNameStatus).toBe('valid');
    expect(component.canAdvance).toBeTrue();
  }));

  it('renders the Create button only on the last step and enables it when valid', fakeAsync(() => {
    fillValidForm();

    component.currentStep = 3;
    fixture.detectChanges();

    expect(element('[data-testid="create-group-next"]')).toBeNull();
    expect(submitButton().disabled).toBeFalse();
    expect(component.canSubmit).toBeTrue();
  }));

  it('drives the wizard through to a successful create', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    expect(component.canAdvance).toBeTrue();
    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(1);

    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();
    expect(component.canAdvance).toBeTrue();
    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(2);

    component.confirmGroupPasswordControl.setValue('password1');
    component.confirmAdminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();
    expect(component.canAdvance).toBeTrue();
    component.nextClicked();
    fixture.detectChanges();
    expect(component.currentStep).toBe(3);

    component.yourNameControl.setValue('Mike');
    component.timeZoneControl.setValue('Europe/London');
    fixture.detectChanges();
    expect(component.canSubmit).toBeTrue();

    submitButton().click();

    httpMock.expectOne(createUrl).flush(createdGroup());
    httpMock.expectOne(loginUrl).flush(loginResponse());

    expect(router.navigate).toHaveBeenCalledWith(['page/select-user', 42]);
    expect(dialogRef.close).toHaveBeenCalled();
  }));

  // ---- Field validation and status ----

  it('checks group-name availability as you type and shows the pending spinner', fakeAsync(() => {
    component.groupNameControl.setValue('MIKES-FRIENDS');
    tick(NAME_CHECK_DEBOUNCE_MS);
    fixture.detectChanges();

    expect(component.groupNameStatus).toBe('pending');
    expect(element('.group-name-status-spinner')).toBeTruthy();

    flushNameCheck('MIKES-FRIENDS', false);

    expect(component.groupNameStatus).toBe('valid');
    expect(component.groupNameStatusMessage).toBe('Group name is available');
    expect(element('.group-name-status-spinner')).toBeNull();
  }));

  it('is invalid when the group name is already taken', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS', true);

    expect(component.groupNameControl.hasError('groupNameTaken')).toBeTrue();
    expect(component.groupNameStatus).toBe('invalid');
    expect(component.groupNameStatusMessage).toBe('That group name is already taken');
  }));

  it('reports a failed availability check and allows a retry', fakeAsync(() => {
    component.groupNameControl.setValue('MIKES-FRIENDS');
    tick(NAME_CHECK_DEBOUNCE_MS);
    httpMock.expectOne(req => req.url === checkNameUrl).flush('boom', {status: 500, statusText: 'Server Error'});
    tick();
    fixture.detectChanges();

    expect(component.groupNameControl.hasError('checkFailed')).toBeTrue();
    expect(component.groupNameStatus).toBe('invalid');
    expect(component.groupNameStatusMessage).toContain('Could not verify');
  }));

  it('is invalid when the admin passphrase equals the group password', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('password1');
    component.yourNameControl.setValue('Mike');
    fixture.detectChanges();

    expect(component.groupForm.hasError('passphraseMatchesPassword')).toBeTrue();
    expect(component.passphraseStatus).toBe('invalid');
    expect(component.passphraseStatusMessage)
      .toBe('Admin passphrase must be different from the group password');
    expect(component.groupForm.valid).toBeFalse();
  }));

  it('hides the passphrase hint on desktop while the mismatch error is shown', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.currentStep = 1;
    component.showInlineErrors = true;
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('password1');
    fixture.detectChanges();

    expect(component.showPassphraseHint).toBeFalse();
    expect(element('mat-hint')).toBeNull();

    component.adminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();

    expect(component.showPassphraseHint).toBeTrue();
    expect(element('mat-hint')).toBeTruthy();
  }));

  it('keeps the mismatch visible via the popover on touch while the hint stays', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.currentStep = 1;
    component.showInlineErrors = false;
    component.isTouchOnly = true;
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('password1');
    fixture.detectChanges();

    expect(component.showPassphraseHint).toBeTrue();
    expect(element('#admin-passphrase-status-hint')).toBeTruthy();
  }));

  it('is invalid when your name is only whitespace', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue('   ');
    fixture.detectChanges();

    expect(component.yourNameControl.hasError('blank')).toBeTrue();
    expect(component.groupForm.valid).toBeFalse();
  }));

  it('defaults the time zone to the browser zone and renders the select on the last step', fakeAsync(() => {
    expect(component.timeZoneControl.value).toBe(browserTimeZone());

    component.currentStep = 3;
    fixture.detectChanges();

    expect(element('[data-testid="create-group-timezone"]')).toBeTruthy();
  }));

  it('blocks submission and shows an inline error without a timezone', fakeAsync(() => {
    fillValidForm();
    component.showInlineErrors = true;
    component.timeZoneControl.setValue(null);
    component.timeZoneControl.markAsTouched();
    component.currentStep = 3;
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeFalse();
    expect(component.canSubmit).toBeFalse();
    expect(submitButton().disabled).toBeTrue();
    expect(element('mat-error')?.textContent).toContain('Choose your time zone');

    component.continueClicked();
    expect(component.submitting).toBeFalse();
    httpMock.expectNone(createUrl);
  }));

  it('enables the submit button when every field is valid', fakeAsync(() => {
    fillValidForm();

    expect(component.groupForm.valid).toBeTrue();
    expect(component.canSubmit).toBeTrue();
    expect(component.passwordStatus).toBe('valid');
    expect(component.passphraseStatus).toBe('valid');
    expect(component.yourNameStatus).toBe('valid');

    component.currentStep = 3;
    fixture.detectChanges();
    expect(submitButton().disabled).toBeFalse();
  }));

  it('closes the dialog when Cancel is clicked', fakeAsync(() => {
    element('[data-testid="create-group-cancel"]')?.click();

    expect(dialogRef.close).toHaveBeenCalled();
  }));

  // ---- Submission, entry, and error handling ----

  it('POSTs the create request with the trimmed your-name as the roster', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.confirmGroupPasswordControl.setValue('password1');
    component.confirmAdminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue(' Mike ');
    component.timeZoneControl.setValue('Europe/London');
    fixture.detectChanges();

    component.continueClicked();

    const req = httpMock.expectOne(createUrl);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      members: [{displayName: 'Mike', timeZone: 'Europe/London'}]
    });

    req.flush(createdGroup());
    httpMock.expectOne(loginUrl).flush(loginResponse());
  }));

  it('sends only one create request when submitted twice', fakeAsync(() => {
    fillValidForm();

    component.continueClicked();
    component.continueClicked();

    const requests = httpMock.match(createUrl);
    expect(requests.length).toBe(1);

    requests[0].flush(createdGroup());
    httpMock.expectOne(loginUrl).flush(loginResponse());
  }));

  it('on success logs in, stores the token, closes and enters the group', fakeAsync(() => {
    fillValidForm();

    component.continueClicked();
    expect(component.submitting).toBeTrue();

    httpMock.expectOne(createUrl).flush(createdGroup());

    const loginReq = httpMock.expectOne(loginUrl);
    expect(loginReq.request.method).toBe('POST');
    expect(loginReq.request.body).toEqual({groupName: 'MIKES-FRIENDS', password: 'password1'});
    loginReq.flush(loginResponse());

    expect(localStorage.getItem('convoke.jwt')).toBe('header.payload.signature');
    expect(component.submitting).toBeFalse();
    expect(dialogRef.close).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['page/select-user', 42]);
  }));

  it('shows the server message on a duplicate group name (409) and returns to the name step', fakeAsync(() => {
    fillValidForm();
    component.currentStep = 3;
    fixture.detectChanges();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'A group with that name already exists',
      {status: 409, statusText: 'Conflict'}
    );
    httpMock.expectNone(loginUrl);
    resolveNameRecheck();

    expect(component.currentStep).toBe(0);
    expect(component.createError).toBe('A group with that name already exists');
    expect(component.groupNameControl.hasError('groupNameTaken')).toBeTrue();
    expect(component.groupNameStatus).toBe('invalid');
    expect(component.createdGroup).toBeNull();
    const errorEl = element('[data-testid="create-group-error"]');
    expect(errorEl).toBeTruthy();
    expect(errorEl?.textContent).toContain('A group with that name already exists');
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  }));

  it('shows the server message on a validation failure (400)', fakeAsync(() => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'Group password must be at least 8 characters',
      {status: 400, statusText: 'Bad Request'}
    );
    fixture.detectChanges();

    expect(component.createError).toBe('Group password must be at least 8 characters');
  }));

  it('shows a generic message on a server error', fakeAsync(() => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush('boom', {status: 500, statusText: 'Server Error'});
    fixture.detectChanges();

    expect(component.createError).toBe('Something went wrong. Please try again.');
  }));

  it('shows a generic message on a network error', fakeAsync(() => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(component.createError).toBe('Something went wrong. Please try again.');
  }));

  it('explains a successful create with a failed sign-in and disables resubmission', fakeAsync(() => {
    fillValidForm();
    component.currentStep = 3;
    fixture.detectChanges();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(createdGroup());
    httpMock.expectOne(loginUrl).flush('boom', {status: 500, statusText: 'Server Error'});
    fixture.detectChanges();

    expect(component.createError).toContain('Your group was created');
    expect(component.createError).toContain('Enter Group Name');
    expect(component.createdGroup).not.toBeNull();
    expect(component.canSubmit).toBeFalse();
    expect(submitButton().disabled).toBeTrue();
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  }));

  it('never logs the password or admin passphrase', fakeAsync(() => {
    const logSpy = spyOn(console, 'log');
    const errorSpy = spyOn(console, 'error');

    fillValidForm();
    component.continueClicked();
    httpMock.expectOne(createUrl).flush(createdGroup());
    httpMock.expectOne(loginUrl).flush(loginResponse());

    const logged = [...logSpy.calls.allArgs(), ...errorSpy.calls.allArgs()]
      .map(args => args.map(arg => String(arg)).join(' '))
      .join(' | ');

    expect(logged).not.toContain('password1');
    expect(logged).not.toContain('adminpass1');
  }));

  it('never logs the password or admin passphrase on a failure', fakeAsync(() => {
    const logSpy = spyOn(console, 'log');
    const errorSpy = spyOn(console, 'error');

    fillValidForm();
    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'A group with that name already exists',
      {status: 409, statusText: 'Conflict'}
    );
    resolveNameRecheck();

    const logged = [...logSpy.calls.allArgs(), ...errorSpy.calls.allArgs()]
      .map(args => args.map(arg => String(arg)).join(' '))
      .join(' | ');

    expect(logged).not.toContain('password1');
    expect(logged).not.toContain('adminpass1');
  }));
});
