import {ComponentFixture, fakeAsync, TestBed, tick} from '@angular/core/testing';
import {ReactiveFormsModule} from '@angular/forms';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatInputModule} from '@angular/material/input';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {By} from '@angular/platform-browser';
import {Router} from '@angular/router';
import {ExistingGroupDialogComponent} from './existing-group-dialog.component';
import {environment} from '../../../environments/environment';

const NAME_CHECK_DEBOUNCE_MS = 400;

describe('ExistingGroupDialogComponent', () => {
  let fixture: ComponentFixture<ExistingGroupDialogComponent>;
  let component: ExistingGroupDialogComponent;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ExistingGroupDialogComponent>>;
  let router: jasmine.SpyObj<Router>;
  let httpMock: HttpTestingController;

  const loginUrl = `${environment.baseUrl}/api/auth/login`;
  const checkNameUrl = `${environment.baseUrl}/api/groups/check-name`;

  beforeEach(() => {
    localStorage.clear();
    dialogRef = jasmine.createSpyObj<MatDialogRef<ExistingGroupDialogComponent>>('MatDialogRef', ['close']);
    router = jasmine.createSpyObj<Router>('Router', ['navigate']);

    TestBed.configureTestingModule({
      declarations: [ExistingGroupDialogComponent],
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

    fixture = TestBed.createComponent(ExistingGroupDialogComponent);
    component = fixture.componentInstance;
    httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
  });

  function element(selector: string): HTMLElement | null {
    const debugElement = fixture.debugElement.query(By.css(selector));
    return debugElement ? debugElement.nativeElement as HTMLElement : null;
  }

  function continueButton(): HTMLButtonElement {
    return element('[data-testid="existing-group-continue"]') as HTMLButtonElement;
  }

  function loginErrorText(): string {
    return element('[data-testid="existing-group-login-error"]')?.textContent?.trim() ?? '';
  }

  function renderThrottleMessage(): void {
    fixture.detectChanges();
    tick(0);
    fixture.detectChanges();
  }

  function enterExistingGroupCredentials(): void {
    component.groupNameControl.setValue('MyGroup');
    tick(NAME_CHECK_DEBOUNCE_MS);
    httpMock.expectOne(req => req.url === checkNameUrl).flush({
      name: 'MyGroup',
      exists: true,
      available: false,
      message: 'That name is already taken'
    });
    fixture.detectChanges();

    component.groupPasswordControl.setValue('password1');
    fixture.detectChanges();
  }

  it('shows the wait time in seconds and disables Continue while throttled', fakeAsync(() => {
    enterExistingGroupCredentials();

    component.continueClicked();
    httpMock.expectOne(loginUrl).flush('', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: {'Retry-After': '45'}
    });
    renderThrottleMessage();

    expect(loginErrorText()).toBe('Too many failed attempts. Try again in 45 seconds.');
    expect(continueButton().disabled).toBeTrue();

    continueButton().click();
    httpMock.expectNone(loginUrl);

    tick(45000);
    fixture.detectChanges();

    expect(loginErrorText()).toBe('');
    expect(continueButton().disabled).toBeFalse();
  }));

  it('rounds a long wait up to minutes and re-enables Continue when it ends', fakeAsync(() => {
    enterExistingGroupCredentials();

    component.continueClicked();
    httpMock.expectOne(loginUrl).flush('', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: {'Retry-After': '120'}
    });
    renderThrottleMessage();

    expect(loginErrorText()).toBe('Too many failed attempts. Try again in 2 minutes.');
    expect(continueButton().disabled).toBeTrue();

    tick(120000);
    fixture.detectChanges();

    expect(loginErrorText()).toBe('');
    expect(continueButton().disabled).toBeFalse();
  }));

  it('falls back to a general wait message and still disables Continue for the lockout', fakeAsync(() => {
    enterExistingGroupCredentials();

    component.continueClicked();
    httpMock.expectOne(loginUrl).flush('', {
      status: 429,
      statusText: 'Too Many Requests'
    });
    renderThrottleMessage();

    expect(loginErrorText()).toBe('Too many failed attempts. Try again in a few minutes.');
    expect(continueButton().disabled).toBeTrue();

    tick(180000);
    fixture.detectChanges();

    expect(loginErrorText()).toBe('');
    expect(continueButton().disabled).toBeFalse();
  }));

  it('still shows the invalid credentials message on a 401', fakeAsync(() => {
    enterExistingGroupCredentials();

    component.continueClicked();
    httpMock.expectOne(loginUrl).flush('', {status: 401, statusText: 'Unauthorized'});
    fixture.detectChanges();

    expect(loginErrorText()).toBe('Invalid group name or password');
    expect(continueButton().disabled).toBeFalse();
  }));

  it('shows no message and enters the group on a successful login', fakeAsync(() => {
    enterExistingGroupCredentials();

    component.continueClicked();
    httpMock.expectOne(loginUrl).flush({
      token: 'header.payload.signature',
      groupId: 7,
      groupName: 'MyGroup'
    });
    fixture.detectChanges();

    expect(loginErrorText()).toBe('');
    expect(dialogRef.close).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['page/select-user', 7]);
  }));
});
