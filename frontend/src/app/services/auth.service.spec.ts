import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {AuthService, JwtClaims, LoginResponse} from './auth.service';
import {environment} from '../../environments/environment';

describe('AuthService', () => {
  let service: AuthService;
  let httpMock: HttpTestingController;
  const tokenKey = 'convoke.jwt';

  function tokenFor(claims: JwtClaims): string {
    const payload = btoa(JSON.stringify(claims))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');
    return `header.${payload}.signature`;
  }

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [AuthService]
    });
    service = TestBed.inject(AuthService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
  });

  it('keeps the existing login contract and stores the returned JWT', () => {
    const token = tokenFor({
      groupId: 7,
      groupName: 'MyGroup',
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    const response: LoginResponse = {token, groupId: 7, groupName: 'MyGroup'};

    service.login('MyGroup', 'group123').subscribe();

    const request = httpMock.expectOne(`${environment.baseUrl}/api/auth/login`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({groupName: 'MyGroup', password: 'group123'});
    request.flush(response);

    expect(localStorage.getItem(tokenKey)).toBe(token);
    expect(service.getToken()).toBe(token);
    expect(service.groupId()).toBe(7);
    expect(service.claims()?.groupName).toBe('MyGroup');
    expect(service.isAuthenticated()).toBe(true);
  });

  it('adopts a rename response and updates claims without another login', () => {
    const token = tokenFor({
      groupId: 7,
      groupName: 'RenamedGroup',
      exp: Math.floor(Date.now() / 1000) + 3600
    });

    service.adoptSession({token, groupId: 7, groupName: 'RenamedGroup'});

    expect(service.getToken()).toBe(token);
    expect(service.groupId()).toBe(7);
    expect(service.claims()?.groupName).toBe('RenamedGroup');
    expect(service.isAuthenticated()).toBe(true);
    expect(localStorage.getItem(tokenKey)).toBe(token);
  });

  it('persists only the JWT when adopting a session, never admin or group credentials', () => {
    const token = tokenFor({
      groupId: 7,
      groupName: 'RenamedGroup',
      exp: Math.floor(Date.now() / 1000) + 3600
    });

    service.adoptSession({token, groupId: 7, groupName: 'RenamedGroup'});

    expect(localStorage.length).toBe(1);
    expect(localStorage.getItem(tokenKey)).toBe(token);
    expect(localStorage.getItem('adminPassphrase')).toBeNull();
    expect(localStorage.getItem('groupPassword')).toBeNull();
    expect(JSON.stringify(localStorage)).not.toContain('admin456');
    expect(JSON.stringify(localStorage)).not.toContain('group123');
  });

  it('clears the stored JWT on logout', () => {
    const token = tokenFor({
      groupId: 7,
      groupName: 'MyGroup',
      exp: Math.floor(Date.now() / 1000) + 3600
    });
    service.adoptSession({token, groupId: 7, groupName: 'MyGroup'});

    service.logout();

    expect(localStorage.getItem(tokenKey)).toBeNull();
    expect(service.getToken()).toBeNull();
    expect(service.isAuthenticated()).toBe(false);
    expect(service.groupId()).toBeNull();
  });
});
