import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {AuthService, JwtClaims, LoginResponse, LoginThrottledError, TOKEN_KEY} from './auth.service';
import {MemberSessionService, MEMBER_KEY} from './member-session.service';
import {environment} from '../../environments/environment';

describe('AuthService', () => {
  let service: AuthService;
  let memberSession: MemberSessionService;
  let httpMock: HttpTestingController;

  function tokenFor(claims: JwtClaims): string {
    const payload = btoa(JSON.stringify(claims))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');
    return `header.${payload}.signature`;
  }

  function activeToken(groupId: number, groupName: string): string {
    return tokenFor({
      groupId,
      groupName,
      exp: Math.floor(Date.now() / 1000) + 3600
    });
  }

  function configure(): void {
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [AuthService]
    });
    service = TestBed.inject(AuthService);
    memberSession = TestBed.inject(MemberSessionService);
    httpMock = TestBed.inject(HttpTestingController);
  }

  function reload(): void {
    TestBed.resetTestingModule();
    configure();
  }

  beforeEach(() => {
    localStorage.clear();
    TestBed.resetTestingModule();
    configure();
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
    TestBed.resetTestingModule();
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

    expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
    expect(service.getToken()).toBe(token);
    expect(service.groupId()).toBe(7);
    expect(service.claims()?.groupName).toBe('MyGroup');
    expect(service.isAuthenticated()).toBe(true);
  });

  it('surfaces a 429 login as a typed throttled error carrying the retry-after seconds', () => {
    let caught: unknown;

    service.login('MyGroup', 'group123').subscribe({error: (error: unknown) => {
      caught = error;
    }});

    httpMock.expectOne(`${environment.baseUrl}/api/auth/login`).flush('', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: {'Retry-After': '45'}
    });

    expect(caught).toBeInstanceOf(LoginThrottledError);
    if (caught instanceof LoginThrottledError) {
      expect(caught.retryAfterSeconds).toBe(45);
    }
  });

  it('falls back when the retry-after header is missing', () => {
    let caught: unknown;

    service.login('MyGroup', 'group123').subscribe({error: (error: unknown) => {
      caught = error;
    }});

    httpMock.expectOne(`${environment.baseUrl}/api/auth/login`).flush('', {
      status: 429,
      statusText: 'Too Many Requests'
    });

    expect(caught).toBeInstanceOf(LoginThrottledError);
    if (caught instanceof LoginThrottledError) {
      expect(caught.retryAfterSeconds).toBeNull();
    }
  });

  it('falls back when the retry-after header is not a positive number', () => {
    let caught: unknown;

    service.login('MyGroup', 'group123').subscribe({error: (error: unknown) => {
      caught = error;
    }});

    httpMock.expectOne(`${environment.baseUrl}/api/auth/login`).flush('', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: {'Retry-After': 'later'}
    });

    expect(caught).toBeInstanceOf(LoginThrottledError);
    if (caught instanceof LoginThrottledError) {
      expect(caught.retryAfterSeconds).toBeNull();
    }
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
    expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
  });

  it('persists only the JWT and the selected member, never credentials', () => {
    const token = activeToken(7, 'RenamedGroup');

    service.adoptSession({token, groupId: 7, groupName: 'RenamedGroup'});
    memberSession.setActiveMember({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});

    expect(localStorage.length).toBe(2);
    expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
    expect(JSON.parse(localStorage.getItem(MEMBER_KEY) as string))
      .toEqual({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});
    expect(localStorage.getItem('adminPassphrase')).toBeNull();
    expect(localStorage.getItem('groupPassword')).toBeNull();
    expect(JSON.stringify(localStorage)).not.toContain('admin456');
    expect(JSON.stringify(localStorage)).not.toContain('group123');
  });

  it('clears the stored JWT and member on logout', () => {
    service.adoptSession({token: activeToken(7, 'MyGroup'), groupId: 7, groupName: 'MyGroup'});
    memberSession.setActiveMember({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});

    service.logout();

    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(memberSession.currentMember()).toBeNull();
    expect(service.getToken()).toBeNull();
    expect(service.isAuthenticated()).toBe(false);
    expect(service.groupId()).toBeNull();
  });

  it('clears the stored member when logging into a different group', () => {
    memberSession.setActiveMember({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});

    service.login('MyGroup', 'group123').subscribe();
    const sameGroup = httpMock.expectOne(`${environment.baseUrl}/api/auth/login`);
    sameGroup.flush({token: activeToken(7, 'MyGroup'), groupId: 7, groupName: 'MyGroup'});

    expect(memberSession.currentMember()).not.toBeNull();

    service.login('OtherGroup', 'group123').subscribe();
    const otherGroup = httpMock.expectOne(`${environment.baseUrl}/api/auth/login`);
    otherGroup.flush({token: activeToken(8, 'OtherGroup'), groupId: 8, groupName: 'OtherGroup'});

    expect(memberSession.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
  });

  it('keeps the stored member when the token belongs to the same group', () => {
    service.adoptSession({token: activeToken(7, 'MyGroup'), groupId: 7, groupName: 'MyGroup'});
    memberSession.setActiveMember({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});

    service.adoptSession({token: activeToken(7, 'RenamedGroup'), groupId: 7, groupName: 'RenamedGroup'});

    expect(memberSession.currentMember()).toEqual({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});
  });

  it('clears the stored member when the stored token is expired', () => {
    localStorage.setItem(TOKEN_KEY, tokenFor({
      groupId: 7,
      groupName: 'MyGroup',
      exp: Math.floor(Date.now() / 1000) - 60
    }));
    localStorage.setItem(MEMBER_KEY, JSON.stringify({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'}));

    reload();

    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(memberSession.currentMember()).toBeNull();
  });

  it('clears the stored member when no token is stored', () => {
    localStorage.setItem(MEMBER_KEY, JSON.stringify({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'}));

    reload();

    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(memberSession.currentMember()).toBeNull();
  });

  describe('validateSession', () => {
    const sessionUrl = `${environment.baseUrl}/api/auth/session`;

    it('returns true and keeps the token on 204', () => {
      const token = activeToken(7, 'MyGroup');
      service.adoptSession({token, groupId: 7, groupName: 'MyGroup'});
      let result: boolean | undefined;

      service.validateSession().subscribe(value => {
        result = value;
      });

      const request = httpMock.expectOne(sessionUrl);
      expect(request.request.method).toBe('GET');
      request.flush(null, {status: 204, statusText: 'No Content'});

      expect(result).toBeTrue();
      expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
      expect(service.getToken()).toBe(token);
      expect(service.isSessionChecked()).toBeTrue();
    });

    it('clears the stored token and member and returns false on 401', () => {
      const token = activeToken(7, 'MyGroup');
      service.adoptSession({token, groupId: 7, groupName: 'MyGroup'});
      memberSession.setActiveMember({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'});
      let result: boolean | undefined;

      service.validateSession().subscribe(value => {
        result = value;
      });

      httpMock.expectOne(sessionUrl).flush('', {status: 401, statusText: 'Unauthorized'});

      expect(result).toBeFalse();
      expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
      expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
      expect(service.getToken()).toBeNull();
      expect(memberSession.currentMember()).toBeNull();
      expect(service.isSessionChecked()).toBeFalse();
    });

    it('returns true and keeps the token on a transient 500', () => {
      const token = activeToken(7, 'MyGroup');
      service.adoptSession({token, groupId: 7, groupName: 'MyGroup'});
      let result: boolean | undefined;

      service.validateSession().subscribe(value => {
        result = value;
      });

      httpMock.expectOne(sessionUrl).flush('', {status: 500, statusText: 'Server Error'});

      expect(result).toBeTrue();
      expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
      expect(service.getToken()).toBe(token);
    });
  });
});
