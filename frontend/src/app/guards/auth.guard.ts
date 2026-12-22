import {inject} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {CanActivateFn, Router, UrlTree} from '@angular/router';
import {Observable, of} from 'rxjs';
import {catchError, map} from 'rxjs/operators';
import {AuthService} from '../services/auth.service';
import {GroupService} from '../services/group.service';
import {MemberSessionService} from '../services/member-session.service';

function redirectToOwnGroup(router: Router, url: string, groupId: number): UrlTree {
  const segments = url.split('?')[0].split('#')[0].split('/').filter(segment => segment.length > 0);

  let groupIndex = -1;
  if (segments[0] === 'page' && segments[1] === 'select-user') {
    groupIndex = 2;
  } else if (segments[0] === 'page') {
    groupIndex = 1;
  }

  if (groupIndex >= 0 && segments.length > groupIndex) {
    segments[groupIndex] = String(groupId);
    return router.createUrlTree(['/'].concat(segments));
  }

  return router.createUrlTree(['page/select-user', groupId]);
}

function redirectToMemberSelection(router: Router, groupId: number): UrlTree {
  return router.createUrlTree(['page/select-user', groupId]);
}

export const authGuard: CanActivateFn = (route, state) => {
  const authService = inject(AuthService);
  const router = inject(Router);

  if (!authService.isAuthenticated()) {
    authService.logout();
    return router.createUrlTree(['']);
  }

  const routeGroupId = route.paramMap.get('groupId');
  const tokenGroupId = authService.groupId();

  if (routeGroupId !== null && tokenGroupId === null) {
    // Authenticated but the token carries no group id; treat it as unusable.
    authService.logout();
    return router.createUrlTree(['']);
  }

  if (routeGroupId !== null && tokenGroupId !== null && Number(routeGroupId) !== tokenGroupId) {
    return redirectToOwnGroup(router, state.url, tokenGroupId);
  }

  if (!authService.isSessionChecked()) {
    return authService.validateSession().pipe(
      map(valid => valid ? true : router.createUrlTree(['']))
    );
  }

  return true;
};

export const activeMemberGuard: CanActivateFn = (): boolean | UrlTree | Observable<boolean | UrlTree> => {
  const authService = inject(AuthService);
  const memberSession = inject(MemberSessionService);
  const groupService = inject(GroupService);
  const router = inject(Router);

  const groupId = authService.groupId();
  if (groupId === null) {
    memberSession.clearActiveMember();
    return router.createUrlTree(['']);
  }

  const member = memberSession.currentMember();
  if (member === null || member.groupId !== groupId) {
    memberSession.clearActiveMember();
    return redirectToMemberSelection(router, groupId);
  }

  if (memberSession.isVerified()) {
    return true;
  }

  const groupName = authService.claims()?.groupName;
  if (!groupName) {
    memberSession.clearActiveMember();
    return redirectToMemberSelection(router, groupId);
  }

  return groupService.getGroup(groupName).pipe(
    map(group => {
      const rosterMember = (group.members ?? []).find(candidate =>
        candidate.id === member.id && candidate.groupId === member.groupId);

      if (!rosterMember) {
        memberSession.clearActiveMember();
        return redirectToMemberSelection(router, groupId);
      }

      memberSession.markVerified();
      if (rosterMember.displayName !== member.displayName
        || rosterMember.timeZone !== member.timeZone) {
        memberSession.setActiveMember(rosterMember);
      }
      return true;
    }),
    catchError((error: HttpErrorResponse) => {
      if (error.status === 401) {
        // The auth interceptor logs out and navigates to the welcome route.
        memberSession.clearActiveMember();
        return of(router.createUrlTree(['']));
      }
      // Transient failures let the user through; the next navigation retries.
      return of(true);
    })
  );
};

export const redirectIfAuthenticatedGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const memberSession = inject(MemberSessionService);
  const router = inject(Router);

  if (!authService.isAuthenticated()) {
    return true;
  }

  const groupId = authService.groupId();
  if (groupId === null) {
    memberSession.clearActiveMember();
    return true;
  }

  const member = memberSession.currentMember();
  if (member !== null && member.groupId === groupId) {
    return router.createUrlTree(['page', groupId, 'events']);
  }

  if (member !== null) {
    memberSession.clearActiveMember();
  }
  return redirectToMemberSelection(router, groupId);
};
