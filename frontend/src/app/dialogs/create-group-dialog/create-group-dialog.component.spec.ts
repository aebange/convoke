import {ComponentFixture, TestBed} from '@angular/core/testing';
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

describe('CreateGroupDialogComponent', () => {
  let fixture: ComponentFixture<CreateGroupDialogComponent>;
  let component: CreateGroupDialogComponent;
  let dialogRef: jasmine.SpyObj<MatDialogRef<CreateGroupDialogComponent>>;
  let router: jasmine.SpyObj<Router>;
  let httpMock: HttpTestingController;

  const createUrl = `${environment.baseUrl}/api/groups/create`;
  const loginUrl = `${environment.baseUrl}/api/auth/login`;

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

  function fillValidForm(): void {
    component.groupForm.get('groupName')?.setValue('MIKES-FRIENDS');
    component.groupForm.get('groupPassword')?.setValue('password1');
    component.groupForm.get('adminPassphrase')?.setValue('adminpass1');
    component.memberNames.at(0).setValue('Mike');
    fixture.detectChanges();
  }

  function submitButton(): HTMLButtonElement {
    return fixture.debugElement
      .query(By.css('[data-testid="create-group-submit"]'))
      .nativeElement as HTMLButtonElement;
  }

  // ---- Phase 2: form collection and validation ----

  it('is invalid with the submit button disabled until every field is filled', () => {
    expect(component.groupForm.valid).toBeFalse();
    expect(submitButton().disabled).toBeTrue();

    component.groupForm.get('groupName')?.setValue('MIKES-FRIENDS');
    component.groupForm.get('groupPassword')?.setValue('password1');
    component.groupForm.get('adminPassphrase')?.setValue('adminpass1');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeFalse();
    expect(submitButton().disabled).toBeTrue();

    component.memberNames.at(0).setValue('Mike');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeTrue();
    expect(submitButton().disabled).toBeFalse();
  });

  it('is invalid when the admin passphrase equals the group password', () => {
    fillValidForm();

    component.groupForm.get('adminPassphrase')?.setValue('password1');
    fixture.detectChanges();

    expect(component.groupForm.hasError('passphraseMatchesPassword')).toBeTrue();
    expect(component.groupForm.valid).toBeFalse();
    expect(fixture.nativeElement.textContent)
      .toContain('Admin passphrase must be different from the group password');
  });

  it('is invalid when member names differ only by case and whitespace', () => {
    fillValidForm();

    component.memberNames.at(0).setValue('Ana');
    component.addMember();
    component.memberNames.at(1).setValue(' ana ');
    fixture.detectChanges();

    expect(component.groupForm.hasError('duplicateMemberNames')).toBeTrue();
    expect(component.groupForm.valid).toBeFalse();
  });

  it('adds member rows and never removes the last one', () => {
    expect(component.memberNames.length).toBe(1);

    component.addMember();
    expect(component.memberNames.length).toBe(2);

    component.removeMember(0);
    expect(component.memberNames.length).toBe(1);

    component.removeMember(0);
    expect(component.memberNames.length).toBe(1);
  });

  it('enables the submit button when every field is valid', () => {
    fillValidForm();

    expect(component.groupForm.valid).toBeTrue();
    expect(submitButton().disabled).toBeFalse();
  });

  it('closes the dialog when Cancel is clicked', () => {
    const cancel = fixture.debugElement.query(By.css('[data-testid="create-group-cancel"]'));

    cancel.triggerEventHandler('click', null);

    expect(dialogRef.close).toHaveBeenCalled();
  });

  // ---- Phase 3: submission, entry, and error handling ----

  it('POSTs the create request with trimmed name and member names', () => {
    component.groupForm.get('groupName')?.setValue('MIKES-FRIENDS');
    component.groupForm.get('groupPassword')?.setValue('password1');
    component.groupForm.get('adminPassphrase')?.setValue('adminpass1');
    component.memberNames.at(0).setValue(' Mike ');
    component.addMember();
    component.memberNames.at(1).setValue(' Sarah ');
    fixture.detectChanges();

    component.continueClicked();

    const req = httpMock.expectOne(createUrl);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      memberNames: ['Mike', 'Sarah']
    });

    req.flush(createdGroup());
    httpMock.expectOne(loginUrl).flush(loginResponse());
  });

  it('sends only one create request when submitted twice', () => {
    fillValidForm();

    component.continueClicked();
    component.continueClicked();

    const requests = httpMock.match(createUrl);
    expect(requests.length).toBe(1);

    requests[0].flush(createdGroup());
    httpMock.expectOne(loginUrl).flush(loginResponse());
  });

  it('on success logs in, stores the token, closes and enters the group', () => {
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
  });

  it('shows the server message on a duplicate group name (409) and does not log in', () => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'A group with that name already exists',
      {status: 409, statusText: 'Conflict'}
    );
    httpMock.expectNone(loginUrl);
    fixture.detectChanges();

    expect(component.createError).toBe('A group with that name already exists');
    expect(component.createdGroup).toBeNull();
    const errorEl = fixture.debugElement.query(By.css('[data-testid="create-group-error"]'));
    expect(errorEl).toBeTruthy();
    expect(errorEl.nativeElement.textContent).toContain('A group with that name already exists');
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('shows the server message on a validation failure (400)', () => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'Group password must be at least 8 characters',
      {status: 400, statusText: 'Bad Request'}
    );
    fixture.detectChanges();

    expect(component.createError).toBe('Group password must be at least 8 characters');
  });

  it('shows a generic message on a server error', () => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).flush('boom', {status: 500, statusText: 'Server Error'});
    fixture.detectChanges();

    expect(component.createError).toBe('Something went wrong. Please try again.');
  });

  it('shows a generic message on a network error', () => {
    fillValidForm();

    component.continueClicked();
    httpMock.expectOne(createUrl).error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(component.createError).toBe('Something went wrong. Please try again.');
  });

  it('explains a successful create with a failed sign-in and disables resubmission', () => {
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
  });

  it('never logs the password or admin passphrase', () => {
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
  });

  it('never logs the password or admin passphrase on a failure', () => {
    const logSpy = spyOn(console, 'log');
    const errorSpy = spyOn(console, 'error');

    fillValidForm();
    component.continueClicked();
    httpMock.expectOne(createUrl).flush(
      'A group with that name already exists',
      {status: 409, statusText: 'Conflict'}
    );
    fixture.detectChanges();

    const logged = [...logSpy.calls.allArgs(), ...errorSpy.calls.allArgs()]
      .map(args => args.map(arg => String(arg)).join(' '))
      .join(' | ');

    expect(logged).not.toContain('password1');
    expect(logged).not.toContain('adminpass1');
  });
});
