import {ComponentFixture, TestBed} from '@angular/core/testing';
import {Event as RouterEvent, NavigationEnd, Router} from '@angular/router';
import {Subject} from 'rxjs';
import {MobileFooterComponent} from './mobile-footer.component';
import {NavService} from '../../../services/nav.service';

describe('MobileFooterComponent', () => {
  let fixture: ComponentFixture<MobileFooterComponent>;
  let component: MobileFooterComponent;
  let router: jasmine.SpyObj<Router>;
  let routerEvents: Subject<RouterEvent>;

  beforeEach(() => {
    routerEvents = new Subject<RouterEvent>();
    router = jasmine.createSpyObj<Router>('Router', ['navigate'], {
      events: routerEvents.asObservable(),
      url: '/page/42/events'
    });

    TestBed.configureTestingModule({
      declarations: [MobileFooterComponent],
      providers: [{provide: Router, useValue: router}]
    });

    fixture = TestBed.createComponent(MobileFooterComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('includes a Calendar navigation item between Events and Members', () => {
    expect(component.navItems.map(item => item.route))
      .toEqual(['events', 'calendar', 'members', 'votes', 'history', 'profile']);
    const link = fixture.nativeElement.querySelector(
      '[data-testid="mobile-calendar-link"]') as HTMLElement;
    expect(link).not.toBeNull();
    expect(link.textContent).toContain('Calendar');
  });

  it('navigates to the current group calendar and slides left from events', () => {
    const link = fixture.nativeElement.querySelector(
      '[data-testid="mobile-calendar-link"]') as HTMLElement;

    link.click();
    fixture.detectChanges();

    expect(router.navigate).toHaveBeenCalledWith(['/page', '42', 'calendar']);
    expect(TestBed.inject(NavService).slideDirection$.value).toBe('left');
  });

  it('navigates from the calendar back to events and slides right', () => {
    routerEvents.next(new NavigationEnd(1, '/page/42/calendar', '/page/42/calendar'));
    fixture.detectChanges();
    const link = fixture.nativeElement.querySelector(
      '[data-testid="mobile-events-link"]') as HTMLElement;

    link.click();
    fixture.detectChanges();

    expect(router.navigate).toHaveBeenCalledWith(['/page', '42', 'events']);
    expect(TestBed.inject(NavService).slideDirection$.value).toBe('right');
  });

  it('includes a History navigation item', () => {
    expect(component.navItems.some(item => item.route === 'history')).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('History');
  });

  it('no longer has an Availability item but keeps Profile', () => {
    expect(fixture.nativeElement.querySelector('[data-testid="mobile-availability-link"]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="mobile-profile-link"]')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Profile');
  });

  it('stops observing router events after destruction', () => {
    const routeBeforeDestroy = component.activeRoute;

    fixture.destroy();
    routerEvents.next(new NavigationEnd(1, '/page/42/history', '/page/42/history'));

    expect(component.activeRoute).toBe(routeBeforeDestroy);
  });
});
