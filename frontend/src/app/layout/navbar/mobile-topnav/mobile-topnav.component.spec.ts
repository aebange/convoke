import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MobileTopnavComponent} from './mobile-topnav.component';

describe('MobileTopnavComponent', () => {
  let fixture: ComponentFixture<MobileTopnavComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      declarations: [MobileTopnavComponent]
    }).compileComponents();

    fixture = TestBed.createComponent(MobileTopnavComponent);
    fixture.detectChanges();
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

  function click(element: HTMLElement): void {
    element.click();
    fixture.detectChanges();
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
});
