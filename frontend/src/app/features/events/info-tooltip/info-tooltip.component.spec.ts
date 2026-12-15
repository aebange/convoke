import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {InfoTooltipComponent} from './info-tooltip.component';

describe('InfoTooltipComponent', () => {
  let fixture: ComponentFixture<InfoTooltipComponent>;

  beforeEach(() => {
    TestBed.configureTestingModule({
      declarations: [InfoTooltipComponent],
      imports: [CommonModule]
    });

    fixture = TestBed.createComponent(InfoTooltipComponent);
    fixture.componentInstance.text = 'Helpful explanation';
    fixture.componentInstance.fieldName = 'Description';
    fixture.componentInstance.testId = 'sample-info';
    fixture.detectChanges();
  });

  function trigger(): HTMLButtonElement {
    return (fixture.nativeElement as HTMLElement)
      .querySelector('[data-testid="sample-info"]') as HTMLButtonElement;
  }

  function tooltip(): HTMLElement | null {
    return (fixture.nativeElement as HTMLElement).querySelector('[role="tooltip"]');
  }

  it('renders an icon button with an accessible name and hides the tooltip initially', () => {
    expect(trigger()).not.toBeNull();
    expect(trigger().getAttribute('aria-label')).toBe('More information about Description');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(trigger().getAttribute('aria-describedby')).toBeNull();
    expect(tooltip()).toBeNull();
  });

  it('shows the tooltip on hover and hides it on mouse leave', () => {
    const wrapper = trigger().parentElement as HTMLElement;

    wrapper.dispatchEvent(new MouseEvent('mouseenter'));
    fixture.detectChanges();

    expect(tooltip()?.textContent).toContain('Helpful explanation');
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    expect(trigger().getAttribute('aria-describedby')).toBe(tooltip()?.getAttribute('id') ?? null);

    wrapper.dispatchEvent(new MouseEvent('mouseleave'));
    fixture.detectChanges();

    expect(tooltip()).toBeNull();
  });

  it('shows the tooltip on focus and hides it on blur', () => {
    trigger().dispatchEvent(new FocusEvent('focus'));
    fixture.detectChanges();
    expect(tooltip()?.textContent).toContain('Helpful explanation');

    trigger().dispatchEvent(new FocusEvent('blur'));
    fixture.detectChanges();
    expect(tooltip()).toBeNull();
  });

  it('pins the tooltip open on click and closes it on second click or Escape', () => {
    trigger().click();
    fixture.detectChanges();
    expect(tooltip()?.textContent).toContain('Helpful explanation');

    (trigger().parentElement as HTMLElement).dispatchEvent(new MouseEvent('mouseleave'));
    fixture.detectChanges();
    expect(tooltip()).not.toBeNull();

    trigger().dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape'}));
    fixture.detectChanges();
    expect(tooltip()).toBeNull();

    trigger().click();
    fixture.detectChanges();
    expect(tooltip()).not.toBeNull();

    trigger().click();
    fixture.detectChanges();
    expect(tooltip()).toBeNull();
  });

  it('stops clicks from reaching a surrounding label', () => {
    const wrapper = document.createElement('label');
    const input = document.createElement('input');
    wrapper.appendChild(input);
    wrapper.appendChild(fixture.nativeElement);
    document.body.appendChild(wrapper);
    let wrapperClicks = 0;
    wrapper.addEventListener('click', () => wrapperClicks++);

    const event = new MouseEvent('click', {bubbles: true, cancelable: true});
    trigger().dispatchEvent(event);
    fixture.detectChanges();

    expect(event.defaultPrevented).toBe(true);
    expect(wrapperClicks).toBe(0);
    expect(tooltip()).not.toBeNull();
    wrapper.remove();
  });
});
