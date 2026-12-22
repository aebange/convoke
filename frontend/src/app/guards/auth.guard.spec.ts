import {Component} from '@angular/core';
import {HTTP_INTERCEPTORS} from '@angular/common/http';
import {HttpClientTestingModule, HttpTestingController, TestRequest} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {Router, Routes} from '@angular/router';
import {RouterTestingHarness, RouterTestingModule} from '@angular/router/testing';
import {ActiveMember, GroupDetail, GroupMember} from '../models/groups/group.models';
import {AuthService, TOKEN_KEY} from '../services/auth.service';
import {MemberSessionService, MEMBER_KEY} from '../services/member-session.service';
import {environment} from '../../environments/environment';
import {AuthInterceptor} from '../interceptors/auth.interceptor';
import {activeMemberGuard, authGuard, redirectIfAuthenticatedGuard} from './auth.guard';

@Component({template: '<router-outlet></router-outlet>'})
class ShellStubComponent {
}

@Component({template: ''})
class StubComponent {
}

const routes: Routes = [
  {path: '', component: StubComponent, canActivate: [redirectIfAuthenticatedGuard]},
  {path: 'page/select-user/:groupId', component: StubComponent, canActivate: [authGuard]},
  {
    path: 'page/:groupId',
    component: ShellStubComponent,
    canActivate: [authGuard, activeMemberGuard],
    children: [
      {path: 'events', component: StubComponent},
      {path: 'history', component: StubComponent},
      {path: 'admin', component: StubComponent}
    ]
  },
  {path: '**', component: StubComponent}
];

describe('auth guards', () => {
  const GROUP_ID = 7;
  const GROUP_NAME = 'MyGroup';
  const rosterUrl = `${environment.baseUrl}/api/groups/${GROUP_NAME}`;
  const sessionUrl = `${environment.baseUrl}/api/auth/session`;

  const zoe: ActiveMember = {id: 41, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};

  let harness: RouterTestingHarness;
  let router: Router;
  let authService: AuthService;
  let memberSession: MemberSessionService;
  let httpMock: HttpTestingController;

  function tokenFor(groupId = GROUP_ID, groupName = GROUP_NAME): string {
    const payload = btoa(JSON.stringify({
      sub: 'Test Member',
      groupId,
      groupName,
      exp: Math.floor(Date.now() / 1000) + 3600
    }))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');

    return `test-header.${payload}.test-signature`;
  }

  function asGroupMember(member: ActiveMember): GroupMember {
    return {...member, avatar: 'default', timeZone: 'UTC', createdAt: '2026-01-01T00:00:00'};
  }

  function groupWith(members: GroupMember[]): GroupDetail {
    return {
      id: GROUP_ID,
      name: GROUP_NAME,
      createdAt: '2026-01-01T00:00:00',
      members
    };
  }

  async function createHarness(): Promise<void> {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      declarations: [ShellStubComponent, StubComponent],
      imports: [
        RouterTestingModule.withRoutes(routes),
        HttpClientTestingModule
      ],
      providers: [
        {provide: HTTP_INTERCEPTORS, useClass: AuthInterceptor, multi: true}
      ]
    });

    router = TestBed.inject(Router);
    authService = TestBed.inject(AuthService);
    memberSession = TestBed.inject(MemberSessionService);
    httpMock = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
  }

  async function waitForUrl(expected: string): Promise<void> {
    for (let attempt = 0; attempt < 50; attempt++) {
      if (router.url === expected) {
        return;
      }
      await new Promise(resolve => setTimeout(resolve, 0));
    }
    expect(router.url).toBe(expected);
  }

  async function waitForRosterRequest(): Promise<TestRequest> {
    for (let attempt = 0; attempt < 50; attempt++) {
      const matches = httpMock.match(rosterUrl);
      if (matches.length > 0) {
        return matches[0];
      }
      await new Promise(resolve => setTimeout(resolve, 0));
    }
    throw new Error('Expected a roster request.');
  }

  async function flushSessionIfRequested(status = 204): Promise<void> {
    for (let attempt = 0; attempt < 10; attempt++) {
      const matches = httpMock.match(sessionUrl);
      if (matches.length > 0) {
        if (status >= 400) {
          matches[0].flush('', {status, statusText: 'Error'});
        } else {
          matches[0].flush(null, {status, statusText: 'No Content'});
        }
        return;
      }
      await new Promise(resolve => setTimeout(resolve, 0));
    }
  }

  async function navigate(url: string, sessionStatus = 204): Promise<void> {
    const navigation = harness.navigateByUrl(url);
    await flushSessionIfRequested(sessionStatus);
    await navigation;
  }

  async function navigateWithRoster(url: string, group: GroupDetail | null, status = 200): Promise<void> {
    const navigation = harness.navigateByUrl(url);
    await flushSessionIfRequested();
    const request = await waitForRosterRequest();

    if (status >= 400) {
      request.flush('error', {status, statusText: 'Error'});
    } else {
      request.flush(group as GroupDetail);
    }

    await navigation;
  }

  beforeEach(() => {
    localStorage.clear();
  });

  afterEach(() => {
    if (httpMock) {
      httpMock.verify();
    }
    localStorage.clear();
    TestBed.resetTestingModule();
  });

  it('sends a signed-in user with a saved member from / to events after the roster check', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify(zoe));
    await createHarness();

    await navigateWithRoster('/', groupWith([asGroupMember(zoe)]));

    await waitForUrl(`/page/${GROUP_ID}/events`);
    expect(memberSession.currentMember()).toEqual(zoe);
    expect(memberSession.isVerified()).toBeTrue();
  });

  it('sends a signed-in user without a member from / to member selection', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    await createHarness();

    await navigate('/');

    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(memberSession.currentMember()).toBeNull();
  });

  it('discards a saved member from another group and redirects to member selection', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify({id: 41, groupId: 8, displayName: 'Zoe', timeZone: 'UTC'}));
    await createHarness();

    await navigate('/');

    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(memberSession.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
  });

  it('shows the welcome route after logout and clears the stored identity', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify(zoe));
    await createHarness();

    authService.logout();
    await navigate('/');

    await waitForUrl('/');
    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
  });

  it('redirects every group page to member selection when no member is active', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    await createHarness();

    for (const page of ['events', 'history', 'admin']) {
      await navigate(`/page/${GROUP_ID}/${page}`);
      await waitForUrl(`/page/select-user/${GROUP_ID}`);
      expect(router.url).toBe(`/page/select-user/${GROUP_ID}`);
    }
  });

  it('clears a saved member that is no longer in the roster', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify(zoe));
    await createHarness();

    await navigateWithRoster(`/page/${GROUP_ID}/events`, groupWith([
      asGroupMember({id: 99, groupId: GROUP_ID, displayName: 'Sam', timeZone: 'UTC'})
    ]));

    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(memberSession.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
  });

  it('does not re-check the roster for an already verified member', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    await createHarness();
    memberSession.setActiveMember(zoe);

    await navigate(`/page/${GROUP_ID}/events`);

    await waitForUrl(`/page/${GROUP_ID}/events`);
    httpMock.expectNone(rosterUrl);
    expect(memberSession.isVerified()).toBeTrue();
  });

  it('allows access and leaves the member unverified when the roster check fails', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify(zoe));
    await createHarness();

    await navigateWithRoster(`/page/${GROUP_ID}/events`, null, 500);

    await waitForUrl(`/page/${GROUP_ID}/events`);
    expect(memberSession.currentMember()).toEqual(zoe);
    expect(memberSession.isVerified()).toBeFalse();
  });

  it('ends at the welcome route and clears storage when the roster check is unauthorized', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify(zoe));
    await createHarness();

    await navigateWithRoster(`/page/${GROUP_ID}/events`, null, 401);

    await waitForUrl('/');
    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
  });

  it('keeps member selection reachable without an active member', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    await createHarness();

    await navigate(`/page/select-user/${GROUP_ID}`);

    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(router.url).toBe(`/page/select-user/${GROUP_ID}`);
    expect(memberSession.currentMember()).toBeNull();
  });

  it('returns to member selection after the active member is cleared', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    await createHarness();
    memberSession.setActiveMember(zoe);
    memberSession.clearActiveMember();

    await navigate(`/page/${GROUP_ID}/events`);
    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(router.url).toBe(`/page/select-user/${GROUP_ID}`);

    await navigate('/');
    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(router.url).toBe(`/page/select-user/${GROUP_ID}`);
  });

  it('keeps the token and proceeds when the session check succeeds', async () => {
    const token = tokenFor();
    localStorage.setItem(TOKEN_KEY, token);
    await createHarness();

    await navigate(`/page/select-user/${GROUP_ID}`);

    await waitForUrl(`/page/select-user/${GROUP_ID}`);
    expect(authService.getToken()).toBe(token);
    expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
    expect(authService.isSessionChecked()).toBeTrue();
  });

  it('clears the token and returns to welcome when the session check is unauthorized', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    localStorage.setItem(MEMBER_KEY, JSON.stringify(zoe));
    await createHarness();

    await navigate(`/page/select-user/${GROUP_ID}`, 401);

    await waitForUrl('/');
    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(authService.getToken()).toBeNull();
  });

  it('checks the session only once per page load', async () => {
    localStorage.setItem(TOKEN_KEY, tokenFor());
    await createHarness();
    const validateSpy = spyOn(authService, 'validateSession').and.callThrough();

    await navigate(`/page/select-user/${GROUP_ID}`);
    await navigate(`/page/select-user/${GROUP_ID}`);

    expect(validateSpy).toHaveBeenCalledTimes(1);
    httpMock.expectNone(sessionUrl);
    expect(authService.isSessionChecked()).toBeTrue();
  });
});
