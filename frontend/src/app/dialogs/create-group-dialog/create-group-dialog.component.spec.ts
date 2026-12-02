import {ComponentFixture, fakeAsync, TestBed, tick} from '@angular/core/testing';
import {ReactiveFormsModule} from '@angular/forms';
import {HttpTestingController, HttpClientTestingModule} from '@angular/common/http/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatInputModule} from '@angular/material/input';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {By} from '@angular/platform-browser';
import {Router} from '@angular/router';
import {CreateGroupDialogComponent} from './create-group-dialog.component';
import {environment} from '../../../environments/environment';
import {GroupDetail} from '../../models/groups/group.models';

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
      {id: 43, groupId: 42, displayName: 'Mike', avatar: 'default', createdAt: '2026-12-01T00:00:00'}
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

  function setGroupName(value: string, exists = false): void {
    component.groupNameControl.setValue(value);
    tick(NAME_CHECK_DEBOUNCE_MS);
    httpMock.match(req => req.url === checkNameUrl).forEach(req => req.flush({
      name: value,
      exists,
      available: !exists,
      message: exists ? 'Taken' : 'Available'
    }));
    tick();
    fixture.detectChanges();
  }

  function flushNameRecheck(exists: boolean): void {
    tick(NAME_CHECK_DEBOUNCE_MS);
    httpMock.match(req => req.url === checkNameUrl).forEach(req => req.flush({
      name: 'MIKES-FRIENDS',
      exists,
      available: !exists,
      message: exists ? 'Taken' : 'Available'
    }));
    tick();
    fixture.detectChanges();
  }

  function fillValidForm(): void {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue('Mike');
    fixture.detectChanges();
  }

  function submitButton(): HTMLButtonElement {
    return fixture.debugElement
      .query(By.css('[data-testid="create-group-submit"]'))
      .nativeElement as HTMLButtonElement;
  }

  // ---- Form collection and validation ----

  it('is invalid with the submit button disabled initially', fakeAsync(() => {
    expect(component.groupForm.valid).toBeFalse();
    expect(submitButton().disabled).toBeTrue();
  }));

  it('stays invalid until the name, password, passphrase and your name are filled', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeFalse();
    expect(submitButton().disabled).toBeTrue();

    component.yourNameControl.setValue('Mike');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeTrue();
    expect(submitButton().disabled).toBeFalse();
  }));

  it('checks group-name availability as you type and shows the pending spinner', fakeAsync(() => {
    component.groupNameControl.setValue('MIKES-FRIENDS');
    tick(NAME_CHECK_DEBOUNCE_MS);
    fixture.detectChanges();

    expect(component.groupNameStatus).toBe('pending');
    expect(fixture.debugElement.query(By.css('.group-name-status-spinner'))).toBeTruthy();

    httpMock.match(req => req.url === checkNameUrl).forEach(req => req.flush({
      name: 'MIKES-FRIENDS',
      exists: false,
      available: true,
      message: 'Available'
    }));
    tick();
    fixture.detectChanges();

    expect(component.groupNameStatus).toBe('valid');
    expect(component.groupNameStatusMessage).toBe('Group name is available');
    expect(fixture.debugElement.query(By.css('.group-name-status-spinner'))).toBeNull();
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

  it('is invalid when your name is only whitespace', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue('   ');
    fixture.detectChanges();

    expect(component.yourNameControl.hasError('blank')).toBeTrue();
    expect(component.groupForm.valid).toBeFalse();
  }));

  it('enables the submit button when every field is valid', fakeAsync(() => {
    fillValidForm();

    expect(component.groupForm.valid).toBeTrue();
    expect(component.canSubmit).toBeTrue();
    expect(submitButton().disabled).toBeFalse();
    expect(component.passwordStatus).toBe('valid');
    expect(component.passphraseStatus).toBe('valid');
    expect(component.yourNameStatus).toBe('valid');
  }));

  it('closes the dialog when Cancel is clicked', fakeAsync(() => {
    const cancel = fixture.debugElement.query(By.css('[data-testid="create-group-cancel"]'));

    cancel.triggerEventHandler('click', null);

    expect(dialogRef.close).toHaveBeenCalled();
  }));

  // ---- Submission, entry, and error handling ----

  it('POSTs the create request with the trimmed your-name as the roster', fakeAsync(() => {
    setGroupName('MIKES-FRIENDS');
    component.groupPasswordControl.setValue('password1');
    component.adminPassphraseControl.setValue('adminpass1');
    component.yourNameControl.setValue(' Mike ');
    fixture.detectChanges();

    component.continueClicked();

    const req = httpMock.expectOne(createUrl);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      memberNames: ['Mike']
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

  it('shows the server message on a duplicate group name (409) and does not log in', fakeAsync(() => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'A group with that name already exists',
      {status: 409, statusText: 'Conflict'}
    );
    httpMock.expectNone(loginUrl);
    flushNameRecheck(true);

    expect(component.createError).toBe('A group with that name already exists');
    expect(component.groupNameControl.hasError('groupNameTaken')).toBeTrue();
    expect(component.groupNameStatus).toBe('invalid');
    expect(component.createdGroup).toBeNull();
    const errorEl = fixture.debugElement.query(By.css('[data-testid="create-group-error"]'));
    expect(errorEl).toBeTruthy();
    expect(errorEl.nativeElement.textContent).toContain('A group with that name already exists');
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

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(createdGroup());
    httpMock.expectOne(loginUrl).flush('boom', {status: 500, statusText: 'Server Error'});
    fixture.detectChanges();

    expect(component.createError).toContain('Your group was created');
    expect(component.createError).toContain('Enter Group Name');
    expect(component.createdGroup).not.toBeNull();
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
    flushNameRecheck(true);

    const logged = [...logSpy.calls.allArgs(), ...errorSpy.calls.allArgs()]
      .map(args => args.map(arg => String(arg)).join(' '))
      .join(' | ');

    expect(logged).not.toContain('password1');
    expect(logged).not.toContain('adminpass1');
  }));
});
