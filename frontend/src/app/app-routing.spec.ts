import {CommonModule} from '@angular/common';
import {Component} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {Route, Router, Routes} from '@angular/router';
import {RouterTestingHarness, RouterTestingModule} from '@angular/router/testing';
import {of} from 'rxjs';
import {appRoutes} from './app.module';
import {AvailabilitySummaryComponent} from './features/availability-summary/availability-summary.component';
import {EventCreateComponent} from './features/events/event-create/event-create.component';
import {EventDetailsComponent} from './features/events/event-details/event-details.component';
import {EventEditComponent} from './features/events/event-edit/event-edit.component';
import {AvailabilityService} from './services/availability.service';
import {AuthService} from './services/auth.service';
import {activeMemberGuard, authGuard} from './guards/auth.guard';

@Component({template: '<router-outlet></router-outlet>'})
class ShellStubComponent {
}

@Component({template: ''})
class StubComponent {
}

describe('app routes', () => {
  function pageRoute(): Route | undefined {
    return appRoutes.find(route => route.path === 'page/:groupId');
  }

  function summaryRoute(): Route | undefined {
    return pageRoute()?.children?.find(child => child.path === 'availability-summary');
  }

  it('redirects the old availability URL to the profile route', () => {
    const availabilityRoute: Route | undefined = pageRoute()?.children
      ?.find(child => child.path === 'availability');

    expect(availabilityRoute).toBeDefined();
    expect(availabilityRoute?.redirectTo).toBe('profile');
    expect(availabilityRoute?.component).toBeUndefined();
  });

  it('still has a profile route', () => {
    const profileRoute: Route | undefined = pageRoute()?.children
      ?.find(child => child.path === 'profile');

    expect(profileRoute?.component).toBeDefined();
  });

  it('adds the availability summary under the guarded page route', () => {
    expect(summaryRoute()?.component).toBe(AvailabilitySummaryComponent);
    expect(summaryRoute()?.data?.['animation']).toBe('availability-summary');
    expect(pageRoute()?.canActivate).toEqual([authGuard, activeMemberGuard]);
  });

  it('adds the create and details event routes under the guarded page route', () => {
    const children = pageRoute()?.children ?? [];
    const createRoute = children.find(child => child.path === 'events/new');
    const detailsRoute = children.find(child => child.path === 'events/:eventId');

    expect(createRoute?.component).toBe(EventCreateComponent);
    expect(detailsRoute?.component).toBe(EventDetailsComponent);
    expect(children.indexOf(createRoute!)).toBeLessThan(children.indexOf(detailsRoute!));
    expect(pageRoute()?.canActivate).toEqual([authGuard, activeMemberGuard]);
  });

  it('adds the edit event route before the details route', () => {
    const children = pageRoute()?.children ?? [];
    const editRoute = children.find(child => child.path === 'events/:eventId/edit');
    const detailsRoute = children.find(child => child.path === 'events/:eventId');

    expect(editRoute?.component).toBe(EventEditComponent);
    expect(editRoute?.data?.['animation']).toBe('event-edit');
    expect(children.indexOf(editRoute!)).toBeLessThan(children.indexOf(detailsRoute!));
  });
});

describe('availability summary navigation', () => {
  beforeEach(() => TestBed.resetTestingModule());
  afterEach(() => TestBed.resetTestingModule());

  function summaryRoute(): Route {
    const route = appRoutes.find(candidate => candidate.path === 'page/:groupId')
      ?.children
      ?.find(child => child.path === 'availability-summary');
    if (!route) {
      throw new Error('Expected the availability summary route to exist');
    }
    return route;
  }

  function configure(routes: Routes, auth: Record<string, unknown>): void {
    TestBed.configureTestingModule({
      declarations: [ShellStubComponent, StubComponent, AvailabilitySummaryComponent],
      imports: [CommonModule, RouterTestingModule.withRoutes(routes)],
      providers: [
        {provide: AuthService, useValue: auth as unknown as AuthService},
        {
          provide: AvailabilityService,
          useValue: {
            summary: () => of({
              from: '2026-03-10',
              to: '2026-03-16',
              members: [{
                memberId: 1,
                displayName: 'Alice',
                days: [{
                  date: '2026-03-10',
                  status: 'FREE',
                  windows: []
                }]
              }]
            })
          } as unknown as AvailabilityService
        }
      ]
    });
  }

  it('renders the summary component for the registered route', async () => {
    configure([
      {path: 'page/:groupId', component: ShellStubComponent, children: [summaryRoute()]},
      {path: '', component: StubComponent}
    ], {claims: () => ({groupName: 'MyGroup'})});
    const harness = await RouterTestingHarness.create();

    await harness.navigateByUrl('/page/7/availability-summary');

    expect(harness.routeNativeElement?.querySelector('[data-testid="summary-grid"]')).not.toBeNull();
    expect(harness.routeNativeElement?.textContent).toContain('Alice');
  });

  it('still redirects away from the summary without a session', async () => {
    configure([
      {
        path: 'page/:groupId',
        component: ShellStubComponent,
        canActivate: [authGuard, activeMemberGuard],
        children: [summaryRoute()]
      },
      {path: '', component: StubComponent}
    ], {
      isAuthenticated: () => false,
      logout: () => undefined
    });
    const harness = await RouterTestingHarness.create();

    await harness.navigateByUrl('/page/7/availability-summary');

    expect(TestBed.inject(Router).url).toBe('/');
  });
});
