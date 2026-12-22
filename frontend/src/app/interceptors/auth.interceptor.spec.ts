import {TestBed} from '@angular/core/testing';
import {HTTP_INTERCEPTORS, HttpClient} from '@angular/common/http';
import {HttpClientTestingModule, HttpTestingController, TestRequest} from '@angular/common/http/testing';
import {Router} from '@angular/router';
import {RouterTestingModule} from '@angular/router/testing';
import {AuthInterceptor} from './auth.interceptor';
import {AuthService, TOKEN_KEY} from '../services/auth.service';
import {MemberSessionService} from '../services/member-session.service';
import {ActiveMember} from '../models/groups/group.models';
import {environment} from '../../environments/environment';

describe('AuthInterceptor', () => {
  const GROUP_ID = 7;
  const MEMBER_ID = 41;
  const POST_URL = `${environment.baseUrl}/api/groups/MyGroup/availability`;
  const GET_URL = `${environment.baseUrl}/api/groups/MyGroup/history`;
  const LOGIN_URL = `${environment.baseUrl}/api/auth/login`;
  const CREATE_URL = `${environment.baseUrl}/api/groups/create`;
  const CHECK_NAME_URL = `${environment.baseUrl}/api/groups/check-name`;

  const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};

  let http: HttpClient;
  let httpMock: HttpTestingController;
  let authService: AuthService;
  let memberSession: MemberSessionService;
  let router: Router;
  let token: string;

  function tokenFor(groupId: number): string {
    const payload = btoa(JSON.stringify({
      sub: 'Group',
      groupId,
      groupName: 'MyGroup',
      exp: Math.floor(Date.now() / 1000) + 3600
    }))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');

    return `test-header.${payload}.test-signature`;
  }

  function expectRequest(url: string): TestRequest {
    return httpMock.expectOne(url);
  }

  beforeEach(() => {
    localStorage.clear();
    TestBed.resetTestingModule();
    token = tokenFor(GROUP_ID);
    localStorage.setItem(TOKEN_KEY, token);

    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule, RouterTestingModule],
      providers: [
        {provide: HTTP_INTERCEPTORS, useClass: AuthInterceptor, multi: true}
      ]
    });

    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    authService = TestBed.inject(AuthService);
    memberSession = TestBed.inject(MemberSessionService);
    router = TestBed.inject(Router);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
    TestBed.resetTestingModule();
  });

  it('adds the acting member header and the bearer token to a write request', () => {
    memberSession.setActiveMember(zoe);

    http.post(POST_URL, {}).subscribe();

    const request = expectRequest(POST_URL);
    expect(request.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    request.flush({});
  });

  it('does not add the acting member header to a read request', () => {
    memberSession.setActiveMember(zoe);

    http.get(GET_URL).subscribe();

    const request = expectRequest(GET_URL);
    expect(request.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
    expect(request.request.headers.get('X-Convoke-Member')).toBeNull();
    request.flush({});
  });

  it('does not send the header when no member is active', () => {
    http.post(LOGIN_URL, {}).subscribe();
    http.post(CREATE_URL, {}).subscribe();
    http.get(CHECK_NAME_URL).subscribe();

    const login = expectRequest(LOGIN_URL);
    const create = expectRequest(CREATE_URL);
    const checkName = expectRequest(CHECK_NAME_URL);

    expect(login.request.headers.get('X-Convoke-Member')).toBeNull();
    expect(login.request.headers.get('Authorization')).toBeNull();
    expect(create.request.headers.get('X-Convoke-Member')).toBeNull();
    expect(checkName.request.headers.get('X-Convoke-Member')).toBeNull();

    login.flush({});
    create.flush({});
    checkName.flush({});
  });

  it('does not send the header when the member belongs to another group', () => {
    memberSession.setActiveMember({id: MEMBER_ID, groupId: GROUP_ID + 1, displayName: 'Zoe', timeZone: 'UTC'});

    http.post(POST_URL, {}).subscribe();

    const request = expectRequest(POST_URL);
    expect(request.request.headers.get('X-Convoke-Member')).toBeNull();
    request.flush({});
  });

  it('adds no credential beyond the existing token and the plain member id', () => {
    memberSession.setActiveMember(zoe);

    http.delete(POST_URL).subscribe();

    const request = expectRequest(POST_URL);
    const headers = request.request.headers;
    expect(headers.get('Authorization')).toBe(`Bearer ${token}`);
    expect(headers.get('X-Convoke-Member')).toBe(`${MEMBER_ID}`);

    const tokenDerivedHeaders = headers.keys()
      .filter(key => key !== 'Authorization' && (headers.get(key) ?? '').includes(token));
    expect(tokenDerivedHeaders).toEqual([]);
    request.flush({});
  });

  it('keeps the existing 401 sign-out behaviour', () => {
    memberSession.setActiveMember(zoe);
    const navigate = spyOn(router, 'navigate').and.returnValue(Promise.resolve(true));

    http.post(POST_URL, {}).subscribe({error: () => undefined});

    const request = expectRequest(POST_URL);
    request.flush('', {status: 401, statusText: 'Unauthorized'});

    expect(authService.getToken()).toBeNull();
    expect(memberSession.currentMember()).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['']);
  });
});
