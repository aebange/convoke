import {HttpErrorResponse} from '@angular/common/http';
import {ComponentFixture, fakeAsync, TestBed, tick} from '@angular/core/testing';
import {ReactiveFormsModule} from '@angular/forms';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatInputModule} from '@angular/material/input';
import {MatSelectModule} from '@angular/material/select';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {Router} from '@angular/router';
import {BehaviorSubject, Observable, of, Subject, throwError} from 'rxjs';
import {AdminComponent} from './admin.component';
import {ActiveMember, GroupDetail, GroupMember} from '../../models/groups/group.models';
import {AuthService, LoginResponse, TOKEN_KEY} from '../../services/auth.service';
import {AdminThrottledError, GroupService} from '../../services/group.service';
import {MemberSessionService} from '../../services/member-session.service';

describe('AdminComponent', () => {
  let fixture: ComponentFixture<AdminComponent>;
  let groupService: jasmine.SpyObj<GroupService>;
  let authService: {
    claims: () => {groupId: number; groupName: string; exp: number};
    adoptSession: jasmine.Spy;
    logout: jasmine.Spy;
  };
  let memberSessionService: {
    activeMember$: Observable<ActiveMember | null>;
    clearActiveMember: jasmine.Spy;
  };
  let activeMemberSubject: BehaviorSubject<ActiveMember | null>;
  let router: jasmine.SpyObj<Router>;

  const actor: GroupMember = {
    id: 101,
    groupId: 7,
    displayName: 'Alice',
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-12-01T00:00:00'
  };
  const otherMember: GroupMember = {
    id: 102,
    groupId: 7,
    displayName: 'Bob',
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-12-01T00:00:00'
  };
  const group: GroupDetail = {
    id: 7,
    name: 'MyGroup',
    createdAt: '2026-12-01T00:00:00',
    members: [actor, otherMember]
  };
  const passwordResponse: LoginResponse = {token: 'password-token', groupId: 7, groupName: 'MyGroup'};
  const passphraseResponse: LoginResponse = {token: 'passphrase-token', groupId: 7, groupName: 'MyGroup'};

  beforeEach(() => {
    localStorage.clear();
    groupService = jasmine.createSpyObj<GroupService>('GroupService', [
      'getGroup',
      'verifyAdmin',
      'renameGroup',
      'changeGroupPassword',
      'changeAdminPassphrase',
      'addMemberAsAdmin',
      'removeMemberAsAdmin',
      'deleteGroupAsAdmin'
    ]);
    groupService.getGroup.and.returnValue(of(group));
    groupService.verifyAdmin.and.returnValue(of(undefined));
    groupService.changeGroupPassword.and.returnValue(of(passwordResponse));
    groupService.changeAdminPassphrase.and.returnValue(of(passphraseResponse));
    groupService.removeMemberAsAdmin.and.returnValue(of(undefined));
    groupService.deleteGroupAsAdmin.and.returnValue(of(undefined));

    authService = {
      claims: () => ({groupId: 7, groupName: 'MyGroup', exp: Math.floor(Date.now() / 1000) + 3600}),
      adoptSession: jasmine.createSpy('adoptSession').and.callFake((response: LoginResponse) => {
        localStorage.setItem(TOKEN_KEY, response.token);
      }),
      logout: jasmine.createSpy('logout')
    };
    activeMemberSubject = new BehaviorSubject<ActiveMember | null>(actor);
    memberSessionService = {
      activeMember$: activeMemberSubject.asObservable(),
      clearActiveMember: jasmine.createSpy('clearActiveMember')
    };
    router = jasmine.createSpyObj<Router>('Router', ['navigate']);
    router.navigate.and.returnValue(Promise.resolve(true));

    TestBed.configureTestingModule({
      declarations: [AdminComponent],
      imports: [ReactiveFormsModule, MatFormFieldModule, MatInputModule, MatSelectModule, NoopAnimationsModule],
      providers: [
        {provide: GroupService, useValue: groupService},
        {provide: AuthService, useValue: authService},
        {provide: MemberSessionService, useValue: memberSessionService},
        {provide: Router, useValue: router}
      ]
    });

    fixture = TestBed.createComponent(AdminComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    localStorage.clear();
  });

  function query<T extends Element>(testId: string): T | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as T | null;
  }

  function setInput(testId: string, value: string): void {
    const input = query<HTMLInputElement>(testId);
    expect(input).not.toBeNull();
    input!.value = value;
    input!.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function click(testId: string): void {
    const button = query<HTMLButtonElement>(testId);
    expect(button).not.toBeNull();
    button!.click();
    fixture.detectChanges();
  }

  function setTimeZone(value: string | null): void {
    const control = fixture.componentInstance.addMemberForm.get('timeZone');
    expect(control).not.toBeNull();
    control!.setValue(value);
    control!.markAsTouched();
    fixture.detectChanges();
  }

  function unlock(): void {
    setInput('admin-passphrase', 'admin456');
    click('admin-unlock');
  }

  function renderThrottleMessage(): void {
    fixture.detectChanges();
    tick(0);
    fixture.detectChanges();
  }

  it('shows the signed-in member read-only and no admin operations before unlock', () => {
    expect(query('admin-lock')).not.toBeNull();
    expect(query('admin-unlocked')).toBeNull();
    expect(query('admin-acting-member')?.textContent).toContain('Alice');
    expect(query('admin-actor-select')).toBeNull();
    expect(query('admin-passphrase')).not.toBeNull();
  });

  it('requires a selected member before admin can be unlocked', () => {
    activeMemberSubject.next(null);
    fixture.detectChanges();

    expect(query('admin-acting-member')?.textContent).toContain('No member selected');
    expect(query('admin-needs-member')).not.toBeNull();
    expect(query('admin-lock')).toBeNull();
    expect(query('admin-passphrase')).toBeNull();
    expect(fixture.nativeElement.querySelectorAll('[data-testid="admin-choose-member"]').length).toBe(1);
  });

  it('rejects a stale member from another group', () => {
    activeMemberSubject.next({
      id: 999,
      groupId: 999,
      displayName: 'Other Group Member',
      timeZone: 'UTC'
    });
    fixture.detectChanges();

    expect(query('admin-acting-member')?.textContent).toContain('No member selected');
    expect(query('admin-lock')).toBeNull();
    expect(query('admin-passphrase')).toBeNull();
    expect(groupService.verifyAdmin).not.toHaveBeenCalled();
  });

  it('locks and blocks actions if the session member is cleared after unlock', () => {
    unlock();
    expect(query('admin-unlocked')).not.toBeNull();

    activeMemberSubject.next(null);
    fixture.detectChanges();

    expect(query('admin-acting-member')?.textContent).toContain('No member selected');
    expect(query('admin-unlocked')).toBeNull();
    expect(query('admin-needs-member')).not.toBeNull();
    expect(query('admin-status')?.textContent).toContain('Choose your member name');
    expect(fixture.nativeElement.textContent).not.toContain('Admin unlocked.');
    expect(groupService.renameGroup).not.toHaveBeenCalled();
  });

  it('does not show a green verification state before the server accepts the passphrase', () => {
    setInput('admin-passphrase', 'admin456');

    expect(query('admin-adminPassphrase-status')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Ready to unlock');
  });

  it('shows a checking state while verifying the passphrase', () => {
    const verification = new Subject<void>();
    groupService.verifyAdmin.and.returnValue(verification.asObservable());
    unlock();

    expect(query('admin-adminPassphrase-pending')).not.toBeNull();
    expect(query('admin-adminPassphrase-status')).toBeNull();

    verification.next();
    verification.complete();
    fixture.detectChanges();
  });

  it('submits the passphrase and acting member, then clears the visible secret', () => {
    unlock();

    expect(groupService.verifyAdmin).toHaveBeenCalledWith('MyGroup', {
      adminPassphrase: 'admin456',
      actorMemberId: 101
    });
    expect(query('admin-lock')).toBeNull();
    expect(query('admin-unlocked')).not.toBeNull();
    expect(query<HTMLInputElement>('admin-passphrase')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('admin456');
    expect(localStorage.length).toBe(0);
  });

  it('locks explicitly and requires verification again after leaving the page', () => {
    unlock();
    expect(query('admin-unlocked')).not.toBeNull();

    click('admin-lock-button');

    expect(query('admin-lock')).not.toBeNull();
    expect(query('admin-unlocked')).toBeNull();
    expect(query<HTMLInputElement>('admin-passphrase')?.value).toBe('');

    fixture.destroy();
    fixture = TestBed.createComponent(AdminComponent);
    fixture.detectChanges();

    expect(query('admin-lock')).not.toBeNull();
    expect(query('admin-unlocked')).toBeNull();
  });

  it('marks the field invalid after a rejected passphrase and clears it on edit', () => {
    groupService.verifyAdmin.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 403,
      error: 'Incorrect admin passphrase'
    })));

    unlock();

    expect(query('admin-unlocked')).toBeNull();
    expect(query('admin-status')?.textContent).toContain('Incorrect admin passphrase');
    expect(query('admin-adminPassphrase-status')?.getAttribute('aria-label'))
      .toContain('Incorrect admin passphrase');

    setInput('admin-passphrase', 'different456');

    expect(query('admin-adminPassphrase-status')).toBeNull();
  });

  it('shows validation icons and popover messages for every editable field', () => {
    unlock();

    const invalidFields: Array<[string, string, string]> = [
      ['admin-new-name', 'bad name!', 'Use letters, numbers, hyphens, or underscores'],
      ['admin-new-password', 'short', 'Group password must be at least 8 characters'],
      ['admin-new-passphrase', 'short', 'Admin passphrase must be at least 8 characters'],
      ['admin-new-member', '   ', 'Member name cannot be blank']
    ];

    for (const [testId, value, message] of invalidFields) {
      setInput(testId, value);
      const status = query<HTMLButtonElement>(
        `admin-${testId === 'admin-new-name' ? 'newName'
          : testId === 'admin-new-password' ? 'newPassword'
            : testId === 'admin-new-passphrase' ? 'newAdminPassphrase'
              : 'displayName'}-status`
      );
      expect(status).not.toBeNull();
      expect(status?.getAttribute('aria-label')).toContain(message);

      status!.dispatchEvent(new PointerEvent('pointerup', {pointerType: 'touch', bubbles: true}));
      fixture.detectChanges();

      expect(fixture.nativeElement.textContent).toContain(message);
    }
  });

  it('renders concise gravity hints and the member-removal warning', () => {
    unlock();

    expect(fixture.nativeElement.textContent).toContain('Changes the name everyone uses to sign in.');
    expect(fixture.nativeElement.textContent).toContain('Changes the password everyone uses to sign in.');
    expect(fixture.nativeElement.textContent).toContain('Changes who can manage this group.');
    expect(fixture.nativeElement.textContent).toContain('Removes the member\'s votes, RSVPs, comments, and availability.');
  });

  it('renames the group, adopts the fresh session, and refreshes the displayed name', () => {
    const response: LoginResponse = {token: 'new-token', groupId: 7, groupName: 'RenamedGroup'};
    groupService.renameGroup.and.returnValue(of(response));
    groupService.getGroup.and.returnValue(of({...group, name: 'RenamedGroup'}));
    unlock();

    setInput('admin-new-name', 'RenamedGroup');
    click('admin-rename');

    expect(groupService.renameGroup).toHaveBeenCalledWith('MyGroup', {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newName: 'RenamedGroup'
    });
    expect(authService.adoptSession).toHaveBeenCalledWith(response);
    expect(query('admin-group-name')?.textContent).toContain('RenamedGroup');
  });

  it('changes the group password with the cached admin credentials', () => {
    unlock();

    setInput('admin-new-password', 'newpass123');
    click('admin-change-password');

    expect(groupService.changeGroupPassword).toHaveBeenCalledWith('MyGroup', {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newPassword: 'newpass123'
    });
    expect(authService.adoptSession).toHaveBeenCalledWith(passwordResponse);
    expect(localStorage.getItem(TOKEN_KEY)).toBe(passwordResponse.token);
    expect(query('admin-status')?.textContent).toContain('Group password changed');
  });

  it('changes the admin passphrase and locks again with the new passphrase required', () => {
    unlock();

    setInput('admin-new-passphrase', 'newadmin123');
    click('admin-change-passphrase');

    expect(groupService.changeAdminPassphrase).toHaveBeenCalledWith('MyGroup', {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newAdminPassphrase: 'newadmin123'
    });
    expect(authService.adoptSession).toHaveBeenCalledWith(passphraseResponse);
    expect(localStorage.getItem(TOKEN_KEY)).toBe(passphraseResponse.token);
    expect(query('admin-lock')).not.toBeNull();
    expect(query('admin-unlocked')).toBeNull();
    expect(query('admin-status')?.textContent).toContain('Unlock again');
  });

  it('adds members and reloads the roster', () => {
    const created: GroupMember = {
      id: 103,
      groupId: 7,
      displayName: 'Cara',
      avatar: 'default', timeZone: 'UTC',
      createdAt: '2026-12-01T00:00:00'
    };
    groupService.addMemberAsAdmin.and.returnValue(of(created));
    unlock();
    const loadsBeforeAdd = groupService.getGroup.calls.count();

    setInput('admin-new-member', 'Cara');
    setTimeZone('Europe/London');
    click('admin-add-member');

    expect(groupService.addMemberAsAdmin).toHaveBeenCalledWith('MyGroup', {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      displayName: 'Cara',
      timeZone: 'Europe/London'
    });
    expect(groupService.getGroup.calls.count()).toBeGreaterThan(loadsBeforeAdd);
  });

  it('requires a time zone before adding a member and shows the inline error', () => {
    unlock();
    setInput('admin-new-member', 'Cara');
    setTimeZone(null);

    expect(query('admin-new-member-timezone')).not.toBeNull();
    expect(query('admin-add-member')?.hasAttribute('disabled')).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('Choose a time zone');

    click('admin-add-member');
    expect(groupService.addMemberAsAdmin).not.toHaveBeenCalled();
  });

  it('shows duplicate member errors inline', () => {
    groupService.addMemberAsAdmin.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 400,
      error: 'Member names must be unique'
    })));
    unlock();

    setInput('admin-new-member', 'Alice');
    click('admin-add-member');

    expect(query('admin-status')?.textContent).toContain('Member names must be unique');
  });

  it('removes other members but disables removal of the acting member', () => {
    unlock();
    const loadsBeforeRemove = groupService.getGroup.calls.count();

    const selfButton = query<HTMLButtonElement>('admin-remove-member-101');
    const otherButton = query<HTMLButtonElement>('admin-remove-member-102');
    expect(selfButton?.disabled).toBeTrue();
    expect(selfButton?.textContent).toContain('Signed in');
    expect(otherButton?.disabled).toBeFalse();

    click('admin-remove-member-102');

    expect(groupService.removeMemberAsAdmin).toHaveBeenCalledWith('MyGroup', 102, {
      adminPassphrase: 'admin456',
      actorMemberId: 101
    });
    expect(groupService.getGroup.calls.count()).toBeGreaterThan(loadsBeforeRemove);
  });

  it('requires the exact group name before deleting and then logs out', () => {
    groupService.deleteGroupAsAdmin.and.returnValue(of(undefined));
    unlock();
    click('admin-delete-group');

    expect(query('admin-delete-confirmation')).not.toBeNull();
    setInput('admin-delete-confirmation-name', ' MyGroup ');
    expect(query<HTMLButtonElement>('admin-confirm-delete')?.disabled).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('Type the group name exactly');

    setInput('admin-delete-confirmation-name', 'WrongName');
    click('admin-confirm-delete');
    expect(groupService.deleteGroupAsAdmin).not.toHaveBeenCalled();
    expect(query<HTMLButtonElement>('admin-confirm-delete')?.disabled).toBeTrue();

    setInput('admin-delete-confirmation-name', 'MyGroup');
    expect(query<HTMLButtonElement>('admin-confirm-delete')?.disabled).toBeFalse();
    click('admin-confirm-delete');

    expect(groupService.deleteGroupAsAdmin).toHaveBeenCalledWith('MyGroup', {
      adminPassphrase: 'admin456',
      actorMemberId: 101
    });
    expect(authService.logout).toHaveBeenCalled();
    expect(memberSessionService.clearActiveMember).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['']);
  });

  it('cancels deletion without ending the session', () => {
    unlock();

    click('admin-delete-group');
    expect(query('admin-delete-confirmation')).not.toBeNull();

    click('admin-cancel-delete');

    expect(query('admin-delete-confirmation')).toBeNull();
    expect(groupService.deleteGroupAsAdmin).not.toHaveBeenCalled();
    expect(authService.logout).not.toHaveBeenCalled();
    expect(memberSessionService.clearActiveMember).not.toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('shows backend conflict messages inline for member removal', () => {
    unlock();
    groupService.removeMemberAsAdmin.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409,
      error: 'Member cannot be removed while they have events'
    })));

    click('admin-remove-member-102');

    expect(query('admin-status')?.textContent).toContain('Member cannot be removed while they have events');
  });

  it('shows the throttle countdown inline and disables Unlock after a 429', fakeAsync(() => {
    groupService.verifyAdmin.and.returnValue(throwError(() => new AdminThrottledError(45)));
    unlock();
    renderThrottleMessage();

    const message = query('admin-throttle-message');
    expect(message?.textContent).toContain('Too many failed attempts. Try again in 45 seconds.');
    expect(query<HTMLButtonElement>('admin-unlock')?.disabled).toBeTrue();
    expect(query('admin-status')).toBeNull();
    expect(query('admin-adminPassphrase-status')).toBeNull();
    expect(message?.textContent).not.toContain('admin456');
    expect(fixture.nativeElement.textContent).not.toContain('admin456');
    expect(fixture.nativeElement.textContent).not.toContain('Incorrect admin passphrase');

    click('admin-unlock');
    expect(groupService.verifyAdmin).toHaveBeenCalledTimes(1);

    tick(45000);
    fixture.detectChanges();
    expect(query('admin-throttle-message')).toBeNull();
    expect(query<HTMLButtonElement>('admin-unlock')?.disabled).toBeFalse();
  }));

  it('re-enables the throttled action when the countdown ends and allows a correct passphrase', fakeAsync(() => {
    let calls = 0;
    groupService.verifyAdmin.and.callFake(() => {
      calls++;
      return calls === 1
        ? throwError(() => new AdminThrottledError(45))
        : of(undefined);
    });

    unlock();
    renderThrottleMessage();
    expect(query<HTMLButtonElement>('admin-unlock')?.disabled).toBeTrue();

    tick(45000);
    fixture.detectChanges();
    expect(query('admin-throttle-message')).toBeNull();
    expect(query<HTMLButtonElement>('admin-unlock')?.disabled).toBeFalse();

    click('admin-unlock');

    expect(groupService.verifyAdmin).toHaveBeenCalledTimes(2);
    expect(query('admin-unlocked')).not.toBeNull();
  }));

  it('keeps the generic incorrect passphrase message on a 403 and shows no throttle countdown', fakeAsync(() => {
    groupService.verifyAdmin.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 403,
      error: 'Incorrect admin passphrase'
    })));

    unlock();
    renderThrottleMessage();

    expect(query('admin-status')?.textContent).toContain('Incorrect admin passphrase.');
    expect(query('admin-adminPassphrase-status')?.getAttribute('aria-label'))
      .toContain('Incorrect admin passphrase');
    expect(query('admin-throttle-message')).toBeNull();
  }));

  it('shows the throttle countdown inline when a mutation endpoint is throttled', fakeAsync(() => {
    groupService.renameGroup.and.returnValue(throwError(() => new AdminThrottledError(120)));
    unlock();

    setInput('admin-new-name', 'RenamedGroup');
    click('admin-rename');
    renderThrottleMessage();

    const message = query('admin-throttle-message');
    expect(message?.textContent).toContain('Too many failed attempts. Try again in 2 minutes.');
    expect(query<HTMLButtonElement>('admin-rename')?.disabled).toBeTrue();
    expect(query('admin-status')).toBeNull();
    expect(message?.textContent).not.toContain('admin456');

    tick(120000);
    fixture.detectChanges();
    expect(query('admin-throttle-message')).toBeNull();
    expect(query<HTMLButtonElement>('admin-rename')?.disabled).toBeFalse();
  }));
});
