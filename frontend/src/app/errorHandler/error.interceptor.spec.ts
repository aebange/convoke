import {TestBed} from '@angular/core/testing';
import {HTTP_INTERCEPTORS, HttpClient, HttpErrorResponse} from '@angular/common/http';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {ErrorInterceptor} from './error.interceptor';
import {ErrorService} from './error.service';
import {environment} from '../../environments/environment';

describe('ErrorInterceptor', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;
  let errorService: jasmine.SpyObj<ErrorService>;

  const createUrl = `${environment.baseUrl}/api/groups/create`;
  const loginUrl = `${environment.baseUrl}/api/auth/login`;
  const sessionUrl = `${environment.baseUrl}/api/auth/session`;
  const checkNameUrl = `${environment.baseUrl}/api/groups/check-name`;
  const historyUrl = `${environment.baseUrl}/api/groups/MyGroup/history`;
  const rosterUrl = `${environment.baseUrl}/api/groups/MyGroup`;
  const createMemberUrl = `${environment.baseUrl}/api/groups/MyGroup/members`;

  beforeEach(() => {
    errorService = jasmine.createSpyObj<ErrorService>('ErrorService', ['addError']);

    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [
        {provide: ErrorService, useValue: errorService},
        {provide: HTTP_INTERCEPTORS, useClass: ErrorInterceptor, multi: true}
      ]
    });

    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('rethrows create errors without opening the global error dialog (409)', () => {
    let caught: HttpErrorResponse | undefined;

    http.post(createUrl, {}).subscribe({error: (error: HttpErrorResponse) => {
      caught = error;
    }});

    httpMock.expectOne(createUrl).flush(
      'A group with that name already exists',
      {status: 409, statusText: 'Conflict'}
    );

    expect(caught?.status).toBe(409);
    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('rethrows create validation errors without opening the global error dialog (400)', () => {
    let caught: HttpErrorResponse | undefined;

    http.post(createUrl, {}).subscribe({error: (error: HttpErrorResponse) => {
      caught = error;
    }});

    httpMock.expectOne(createUrl).flush(
      'Group password must be at least 8 characters',
      {status: 400, statusText: 'Bad Request'}
    );

    expect(caught?.status).toBe(400);
    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('still reports unexpected errors from other endpoints', () => {
    http.get(`${environment.baseUrl}/api/something-else`).subscribe({error: () => undefined});

    httpMock.expectOne(`${environment.baseUrl}/api/something-else`).flush(
      'boom',
      {status: 500, statusText: 'Server Error'}
    );

    expect(errorService.addError).toHaveBeenCalledTimes(1);
  });

  it('still keeps login errors inline', () => {
    http.post(loginUrl, {}).subscribe({error: () => undefined});

    httpMock.expectOne(loginUrl).flush('', {status: 401, statusText: 'Unauthorized'});

    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('keeps a rate-limited login error inline', () => {
    http.post(loginUrl, {}).subscribe({error: () => undefined});

    httpMock.expectOne(loginUrl).flush('', {status: 429, statusText: 'Too Many Requests'});

    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('still keeps group-name-check errors inline', () => {
    http.get(checkNameUrl).subscribe({error: () => undefined});

    httpMock.expectOne(checkNameUrl).flush('', {status: 500, statusText: 'Server Error'});

    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('keeps group-history errors inline because the history view renders them', () => {
    http.get(historyUrl).subscribe({error: () => undefined});

    httpMock.expectOne(historyUrl).flush('', {status: 500, statusText: 'Server Error'});

    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('keeps roster errors inline because the selection view renders them', () => {
    http.get(rosterUrl).subscribe({error: () => undefined});

    httpMock.expectOne(rosterUrl).flush('', {status: 500, statusText: 'Server Error'});

    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('keeps member-creation errors inline because the selection view renders them', () => {
    http.post(createMemberUrl, {displayName: 'Zoe'}).subscribe({error: () => undefined});

    httpMock.expectOne(createMemberUrl).flush(
      'Member names must be unique',
      {status: 400, statusText: 'Bad Request'}
    );

    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('keeps admin errors inline and rethrows for the Admin page', () => {
    const adminUrl = `${environment.baseUrl}/api/groups/MyGroup/admin/password`;
    let caught: HttpErrorResponse | undefined;

    http.put(adminUrl, {}).subscribe({error: (error: HttpErrorResponse) => {
      caught = error;
    }});

    httpMock.expectOne(adminUrl).flush(
      'Incorrect admin passphrase',
      {status: 403, statusText: 'Forbidden'}
    );

    expect(caught?.status).toBe(403);
    expect(errorService.addError).not.toHaveBeenCalled();
  });

  it('keeps the session check error inline because the guard handles it', () => {
    http.get(sessionUrl).subscribe({error: () => undefined});

    httpMock.expectOne(sessionUrl).flush('', {status: 401, statusText: 'Unauthorized'});

    expect(errorService.addError).not.toHaveBeenCalled();
  });
});
