import {CommonModule} from '@angular/common';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {RouterTestingModule} from '@angular/router/testing';
import {Router} from '@angular/router';
import {PcSidenavComponent} from './pc-sidenav.component';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService, MEMBER_KEY} from '../../../services/member-session.service';
import {RuntimeEnvironmentService} from '../../../services/runtime-environment.service';

describe('PcSidenavComponent', () => {
  let fixture: ComponentFixture<PcSidenavComponent>;
  let router: Router;
  let memberSessionService: MemberSessionService;
  let runtimeEnvironmentService: {isDevelopmentServer: jasmine.Spy};
  let authService: {groupId: () => number; logout: jasmine.Spy};

  beforeEach(() => {
    localStorage.clear();
    authService = {
      groupId: () => 42,
      logout: jasmine.createSpy('logout')
    };
    runtimeEnvironmentService = {
      isDevelopmentServer: jasmine.createSpy('isDevelopmentServer').and.returnValue(true)
    };

    TestBed.configureTestingModule({
      declarations: [PcSidenavComponent],
      imports: [CommonModule, RouterTestingModule],
      providers: [
        {provide: AuthService, useValue: authService},
        {provide: RuntimeEnvironmentService, useValue: runtimeEnvironmentService}
      ]
    });

    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.returnValue(Promise.resolve(true));
    memberSessionService = TestBed.inject(MemberSessionService);
    fixture = TestBed.createComponent(PcSidenavComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    localStorage.clear();
  });

  it('links to the current group calendar', () => {
    const link = fixture.nativeElement.querySelector(
      '[data-testid="desktop-calendar-link"]') as HTMLAnchorElement;

    expect(link).not.toBeNull();
    expect(link.getAttribute('href')).toBe('/page/42/calendar');
    expect(link.textContent).toContain('Calendar');
  });

  it('links to the current group history', () => {
    const link = fixture.nativeElement.querySelector('[data-testid="desktop-history-link"]') as HTMLAnchorElement;

    expect(link).not.toBeNull();
    expect(link.getAttribute('href')).toBe('/page/42/history');
    expect(link.textContent).toContain('History');
  });

  it('links to the current group profile page and no longer has an availability link', () => {
    const link = fixture.nativeElement.querySelector('[data-testid="desktop-profile-link"]') as HTMLAnchorElement;

    expect(link).not.toBeNull();
    expect(link.getAttribute('href')).toBe('/page/42/profile');
    expect(link.textContent).toContain('Profile');
    expect(fixture.nativeElement.querySelector('[data-testid="desktop-availability-link"]')).toBeNull();
  });

  it('links to the current group admin page', () => {
    const link = fixture.nativeElement.querySelector('[data-testid="desktop-admin-link"]') as HTMLAnchorElement;

    expect(link).not.toBeNull();
    expect(link.getAttribute('href')).toBe('/page/42/admin');
    expect(link.textContent).toContain('Admin');
  });

  it('shows Switch identity below Admin', () => {
    const admin = fixture.nativeElement.querySelector('[data-testid="desktop-admin-link"]');
    const button = fixture.nativeElement.querySelector('[data-testid="desktop-switch-identity"]') as HTMLButtonElement;

    expect(button).not.toBeNull();
    expect(button.tagName).toBe('BUTTON');
    expect(button.textContent).toContain('Switch identity');
    expect(admin.nextElementSibling).toBe(button);
  });

  it('hides Switch identity outside the development server', () => {
    runtimeEnvironmentService.isDevelopmentServer.and.returnValue(false);
    fixture.destroy();
    fixture = TestBed.createComponent(PcSidenavComponent);
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-testid="desktop-switch-identity"]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="desktop-admin-link"]')).not.toBeNull();
  });

  it('switches identity without ending the group session', () => {
    memberSessionService.setActiveMember({id: 41, groupId: 42, displayName: 'Zoe', timeZone: 'UTC'});

    const button = fixture.nativeElement.querySelector('[data-testid="desktop-switch-identity"]') as HTMLButtonElement;
    button.click();
    fixture.detectChanges();

    expect(memberSessionService.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(authService.logout).not.toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/page/select-user', 42]);
  });
});
