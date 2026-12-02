import {CommonModule} from '@angular/common';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {Router} from '@angular/router';
import {MobileTopnavComponent} from './mobile-topnav.component';
import {AuthService} from '../../../services/auth.service';

describe('MobileTopnavComponent', () => {
  let fixture: ComponentFixture<MobileTopnavComponent>;
  let component: MobileTopnavComponent;
  let authService: jasmine.SpyObj<AuthService>;
  let router: jasmine.SpyObj<Router>;

  beforeEach(() => {
    authService = jasmine.createSpyObj<AuthService>('AuthService', ['logout']);
    router = jasmine.createSpyObj<Router>('Router', ['navigate']);

    TestBed.configureTestingModule({
      declarations: [MobileTopnavComponent],
      imports: [CommonModule],
      providers: [
        {provide: AuthService, useValue: authService},
        {provide: Router, useValue: router}
      ]
    });

    fixture = TestBed.createComponent(MobileTopnavComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  it('opens and closes the app menu from the hamburger button', () => {
    const button = byTestId('mobile-menu-button') as HTMLButtonElement;

    expect(byTestId('mobile-app-menu')).toBeNull();

    button.click();
    fixture.detectChanges();

    expect(byTestId('mobile-app-menu')).not.toBeNull();
    expect(button.getAttribute('aria-expanded')).toBe('true');

    button.click();
    fixture.detectChanges();

    expect(byTestId('mobile-app-menu')).toBeNull();
  });

  it('logs out and returns to the welcome route', () => {
    (byTestId('mobile-menu-button') as HTMLButtonElement).click();
    fixture.detectChanges();

    (byTestId('mobile-logout') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(authService.logout).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['']);
    expect(byTestId('mobile-app-menu')).toBeNull();
  });

  it('closes the menu when clicking outside it', () => {
    (byTestId('mobile-menu-button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(byTestId('mobile-app-menu')).not.toBeNull();

    document.dispatchEvent(new MouseEvent('click', {bubbles: true}));
    fixture.detectChanges();

    expect(byTestId('mobile-app-menu')).toBeNull();
  });
});
