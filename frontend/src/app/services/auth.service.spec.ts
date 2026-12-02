import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {AuthService} from './auth.service';
import {environment} from '../../environments/environment';

describe('AuthService', () => {
  const tokenKey = 'convoke.jwt';

  let service: AuthService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    localStorage.removeItem(tokenKey);

    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule]
    });

    service = TestBed.inject(AuthService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.removeItem(tokenKey);
  });

  it('clears the persisted session on logout so a reload starts signed out', () => {
    const token = fakeToken();
    let loginResponse: { token: string; groupId: number; groupName: string } | undefined;

    service.login('MyGroup', 'secret123').subscribe(response => {
      loginResponse = response;
    });

    httpMock.expectOne(`${environment.baseUrl}/api/auth/login`).flush({
      token,
      groupId: 42,
      groupName: 'MyGroup'
    });

    expect(loginResponse?.token).toBe(token);
    expect(localStorage.getItem(tokenKey)).toBe(token);
    expect(service.isAuthenticated()).toBeTrue();

    service.logout();

    expect(localStorage.getItem(tokenKey)).toBeNull();
    expect(service.getToken()).toBeNull();
    expect(service.isAuthenticated()).toBeFalse();
  });

  function fakeToken(): string {
    const payload = btoa(JSON.stringify({
      sub: '42',
      groupId: 42,
      groupName: 'MyGroup',
      iat: 1,
      exp: 4_102_444_800
    })).replace(/=+$/, '');

    return `header.${payload}.signature`;
  }
});
