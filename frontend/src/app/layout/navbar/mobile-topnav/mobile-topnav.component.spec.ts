import {CommonModule} from '@angular/common';
import {HttpClientTestingModule} from '@angular/common/http/testing';
import {HttpClient} from '@angular/common/http';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService, MEMBER_KEY} from '../../../services/member-session.service';
import {RuntimeEnvironmentService} from '../../../services/runtime-environment.service';
import {MobileTopnavComponent} from './mobile-topnav.component';

const TOKEN_KEY = 'convoke.jwt';
const GROUP_ID = 7;
const GROUP_NAME = 'Test Group';

function createSyntheticToken(): string {
  const payload = btoa(JSON.stringify({
    sub: 'Test Member',
    groupId: GROUP_ID,
    groupName: GROUP_NAME,
    exp: Math.floor(Date.now() / 1000) + 3600
  }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');

  return `test-header.${payload}.test-signature`;
}

describe('MobileTopnavComponent', () => {
  let fixture: ComponentFixture<MobileTopnavComponent>;
  let authService: AuthService;
  let memberSessionService: MemberSessionService;
  let runtimeEnvironmentService: {isDevelopmentServer: jasmine.Spy};
  let router: jasmine.SpyObj<Router>;
  let token: string;

  beforeEach(async () => {
    token = createSyntheticToken();
    localStorage.setItem(TOKEN_KEY, token);

    router = jasmine.createSpyObj<Router>('Router', ['navigate']);
    router.navigate.and.returnValue(Promise.resolve(true));
    runtimeEnvironmentService = {
      isDevelopmentServer: jasmine.createSpy('isDevelopmentServer').and.returnValue(true)
    };

    await TestBed.configureTestingModule({
      declarations: [MobileTopnavComponent],
      imports: [CommonModule, HttpClientTestingModule],
      providers: [
        {provide: Router, useValue: router},
        {provide: RuntimeEnvironmentService, useValue: runtimeEnvironmentService}
      ]
    }).compileComponents();

    authService = TestBed.inject(AuthService);
    memberSessionService = TestBed.inject(MemberSessionService);
    fixture = TestBed.createComponent(MobileTopnavComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    localStorage.clear();
  });

  function trigger(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('[data-testid="mobile-menu-toggle"]') as HTMLButtonElement;
  }

  function menu(): HTMLElement {
    return fixture.nativeElement.querySelector('[data-testid="mobile-menu"]') as HTMLElement;
  }

  function logoutButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('[data-testid="mobile-logout"]') as HTMLButtonElement;
  }

  function switchIdentityButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('[data-testid="mobile-switch-identity"]') as HTMLButtonElement;
  }

  function click(element: HTMLElement): void {
    element.click();
    fixture.detectChanges();
  }

  function logout(): void {
    click(trigger());
    click(logoutButton());
  }

  it('starts with an accessible collapsed menu trigger', () => {
    const button = trigger();

    expect(menu().hidden).toBeTrue();
    expect(logoutButton().textContent).toContain('Log out');
    expect(button.tagName).toBe('BUTTON');
    expect(button.getAttribute('type')).toBe('button');
    expect(button.getAttribute('aria-expanded')).toBe('false');
    expect(button.getAttribute('aria-controls')).toBe(menu().id);
    expect(button.getAttribute('aria-label')).toBe('Open app menu');
  });

  it('opens and closes the menu from the trigger', () => {
    click(trigger());

    expect(menu().hidden).toBeFalse();
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    expect(trigger().getAttribute('aria-label')).toBe('Close app menu');

    click(trigger());

    expect(menu().hidden).toBeTrue();
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(trigger().getAttribute('aria-label')).toBe('Open app menu');
  });

  it('keeps the menu open when clicking inside it', () => {
    click(trigger());

    click(menu());

    expect(menu().hidden).toBeFalse();
  });

  it('closes on an outside click without moving focus', () => {
    click(trigger());
    const outsideButton = document.createElement('button');
    document.body.appendChild(outsideButton);
    outsideButton.focus();

    click(outsideButton);

    expect(menu().hidden).toBeTrue();
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(outsideButton);
    outsideButton.remove();
  });

  it('closes on Escape and returns focus to the trigger from inside the menu', () => {
    const button = trigger();
    click(button);
    logoutButton().focus();
    expect(document.activeElement).toBe(logoutButton());

    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
    fixture.detectChanges();

    expect(menu().hidden).toBeTrue();
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(button);
  });

  it('does not move focus when Escape originates outside the menu', () => {
    click(trigger());
    const outsideButton = document.createElement('button');
    document.body.appendChild(outsideButton);
    outsideButton.focus();

    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
    fixture.detectChanges();

    expect(menu().hidden).toBeTrue();
    expect(document.activeElement).toBe(outsideButton);
    outsideButton.remove();
  });

  it('exposes focusable native buttons for keyboard use', () => {
    const button = trigger();
    expect(button.tabIndex).toBe(0);

    button.focus();
    expect(document.activeElement).toBe(button);

    click(button);
    const action = logoutButton();
    expect(action.tagName).toBe('BUTTON');
    expect(action.tabIndex).toBe(0);

    action.focus();
    expect(document.activeElement).toBe(action);
  });

  it('shows an accessible Log out button when open', () => {
    click(trigger());

    const button = logoutButton();
    expect(menu().hidden).toBeFalse();
    expect(button.tagName).toBe('BUTTON');
    expect(button.getAttribute('type')).toBe('button');
    expect(button.textContent).toContain('Log out');
    expect(button.querySelector('i')?.getAttribute('aria-hidden')).toBe('true');
    expect(trigger().querySelector('i')?.getAttribute('aria-hidden')).toBe('true');
  });

  it('opens the current group admin page from the menu', () => {
    click(trigger());

    const admin = fixture.nativeElement.querySelector('[data-testid="mobile-admin-link"]') as HTMLButtonElement;
    expect(admin).not.toBeNull();
    expect(admin.textContent).toContain('Admin');
    click(admin);

    expect(router.navigate).toHaveBeenCalledWith(['/page', GROUP_ID, 'admin']);
    expect(menu().hidden).toBeTrue();
  });

  it('shows Switch identity between Admin and Log out', () => {
    click(trigger());

    const admin = fixture.nativeElement.querySelector('[data-testid="mobile-admin-link"]');
    const switchIdentity = switchIdentityButton();

    expect(menu().hidden).toBeFalse();
    expect(switchIdentity).not.toBeNull();
    expect(switchIdentity.tagName).toBe('BUTTON');
    expect(switchIdentity.textContent).toContain('Switch identity');
    expect(admin.nextElementSibling).toBe(switchIdentity);
    expect(switchIdentity.nextElementSibling).toBe(logoutButton());
  });

  it('hides Switch identity outside the development server', () => {
    runtimeEnvironmentService.isDevelopmentServer.and.returnValue(false);
    fixture.destroy();
    fixture = TestBed.createComponent(MobileTopnavComponent);
    fixture.detectChanges();

    click(trigger());

    expect(menu().hidden).toBeFalse();
    expect(switchIdentityButton()).toBeNull();
    expect(logoutButton()).not.toBeNull();
  });

  it('clears the active member and keeps the group session when switching identity', () => {
    memberSessionService.setActiveMember({id: 41, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'});

    click(trigger());
    click(switchIdentityButton());

    expect(menu().hidden).toBeTrue();
    expect(memberSessionService.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(localStorage.getItem(TOKEN_KEY)).toBe(token);
    expect(authService.isAuthenticated()).toBeTrue();
    expect(router.navigate).toHaveBeenCalledWith(['/page/select-user', GROUP_ID]);
  });

  it('logs out, clears auth state, and navigates after authentication is reset', () => {
    memberSessionService.setActiveMember({id: 41, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'});
    expect(authService.getToken()).toBe(token);
    expect(authService.isAuthenticated()).toBeTrue();
    expect(authService.groupId()).toBe(GROUP_ID);

    router.navigate.and.callFake(() => {
      expect(authService.isAuthenticated()).toBeFalse();
      expect(authService.groupId()).toBeNull();
      return Promise.resolve(true);
    });

    logout();

    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(authService.getToken()).toBeNull();
    expect(authService.isAuthenticated()).toBeFalse();
    expect(authService.groupId()).toBeNull();
    expect(router.navigate).toHaveBeenCalledTimes(1);
    expect(router.navigate).toHaveBeenCalledWith(['']);
    expect(menu().hidden).toBeTrue();
  });

  it('cannot rehydrate the logged-out group session', () => {
    const hydratedAuthService = new AuthService(TestBed.inject(HttpClient), TestBed.inject(MemberSessionService));
    expect(hydratedAuthService.getToken()).toBe(token);
    expect(hydratedAuthService.isAuthenticated()).toBeTrue();
    expect(hydratedAuthService.groupId()).toBe(GROUP_ID);

    logout();

    const freshAuthService = new AuthService(TestBed.inject(HttpClient), TestBed.inject(MemberSessionService));

    expect(localStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(freshAuthService.getToken()).toBeNull();
    expect(freshAuthService.isAuthenticated()).toBeFalse();
    expect(freshAuthService.groupId()).toBeNull();
  });

  it('does not log secrets during logout', () => {
    const consoleLog = spyOn(console, 'log');
    const consoleInfo = spyOn(console, 'info');
    const consoleWarn = spyOn(console, 'warn');
    const consoleError = spyOn(console, 'error');
    const consoleDebug = spyOn(console, 'debug');

    logout();

    [consoleLog, consoleInfo, consoleWarn, consoleError, consoleDebug]
      .forEach(spy => expect(spy).not.toHaveBeenCalled());
    expect(fixture.nativeElement.textContent).not.toContain(token);
  });
});
