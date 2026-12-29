import {ComponentFixture, TestBed} from '@angular/core/testing';
import {Event as RouterEvent, NavigationEnd, Router} from '@angular/router';
import {Subject} from 'rxjs';
import {MobileFooterComponent} from './mobile-footer.component';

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

  it('includes a History navigation item', () => {
    expect(component.navItems.some(item => item.route === 'history')).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('History');
  });

  it('no longer has an Availability item but keeps Profile', () => {
    expect(fixture.nativeElement.querySelector('[data-testid="mobile-availability-link"]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="mobile-profile-link"]')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Profile');
  });

  it('renders exactly the five original items and none links to calendar', () => {
    expect(component.navItems.map(item => item.route))
      .toEqual(['events', 'members', 'votes', 'history', 'profile']);
    expect(fixture.nativeElement.querySelector('[data-testid="mobile-calendar-link"]')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Calendar');
  });

  it('stops observing router events after destruction', () => {
    const routeBeforeDestroy = component.activeRoute;

    fixture.destroy();
    routerEvents.next(new NavigationEnd(1, '/page/42/history', '/page/42/history'));

    expect(component.activeRoute).toBe(routeBeforeDestroy);
  });
});
