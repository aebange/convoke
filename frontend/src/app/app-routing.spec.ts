import {Route} from '@angular/router';
import {appRoutes} from './app.module';

describe('app routes', () => {
  function pageRoute(): Route | undefined {
    return appRoutes.find(route => route.path === 'page/:groupId');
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
});
