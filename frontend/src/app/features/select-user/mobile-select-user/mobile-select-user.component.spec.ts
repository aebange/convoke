import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {MobileSelectUserComponent} from './mobile-select-user.component';
import {PaginationPipe} from '../../../pipes/pagination.pipe';
import {GroupMember} from '../../../models/groups/group.models';

describe('MobileSelectUserComponent', () => {
  let fixture: ComponentFixture<MobileSelectUserComponent>;
  let component: MobileSelectUserComponent;

  const zoe: GroupMember = {
    id: 41,
    groupId: 7,
    displayName: 'Zoe',
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  };

  const sam: GroupMember = {
    id: 42,
    groupId: 7,
    displayName: 'Sam',
    avatar: '{"type":"color","value":"#ff0000"}', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  };

  const mia: GroupMember = {
    id: 43,
    groupId: 7,
    displayName: 'Mia',
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  };

  const noah: GroupMember = {
    id: 44,
    groupId: 7,
    displayName: 'Noah',
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      declarations: [MobileSelectUserComponent, PaginationPipe],
      imports: [NoopAnimationsModule]
    }).compileComponents();

    fixture = TestBed.createComponent(MobileSelectUserComponent);
    component = fixture.componentInstance;
  });

  it('renders the supplied real roster and no hardcoded names', () => {
    component.members = [zoe, sam];
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    const names = Array.from(
      fixture.nativeElement.querySelectorAll('[data-testid="select-user-member-name"]')
    ) as HTMLElement[];

    expect(names.map(name => name.textContent?.trim())).toContain('Zoe');
    expect(names.map(name => name.textContent?.trim())).toContain('Sam');
    expect(text).not.toContain('Andrew');
  });

  it('emits the selected member and shows that member in the confirmation', () => {
    const selected = jasmine.createSpy('selected');
    component.memberSelected.subscribe(selected);
    component.members = [zoe, sam];
    fixture.detectChanges();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();

    expect(selected).toHaveBeenCalledWith(zoe);

    component.selectedMember = zoe;
    component.step = 'confirm';
    fixture.detectChanges();

    const confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Zoe");
    expect((fixture.nativeElement.querySelector('[data-testid="select-user-confirm-step"]') as HTMLElement)
      .classList.contains('translate-x-0')).toBeTrue();
  });

  it('renders avatar values as a neutral presentation, not inline CSS', () => {
    component.members = [sam];
    fixture.detectChanges();

    const avatar = fixture.nativeElement.querySelector('[data-testid="select-user-member-avatar"]');
    expect(avatar.getAttribute('style')).toBeFalsy();
  });

  it('shows loading, failure, and empty roster states', () => {
    component.loading = true;
    component.members = [];
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-loading"]')).not.toBeNull();

    component.loading = false;
    component.failed = true;
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-error"]')).not.toBeNull();

    component.failed = false;
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-empty"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]')).not.toBeNull();
  });

  it('paginates the roster through the rendered page controls', async () => {
    component.members = [zoe, sam, mia, noah];
    fixture.detectChanges();

    const pages = fixture.nativeElement.querySelectorAll('[data-testid="select-user-page"]');
    expect(pages.length).toBeGreaterThan(1);

    (pages[1] as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Noah');
  });

  it('emits retry and add-member requests', () => {
    const retry = jasmine.createSpy('retry');
    const add = jasmine.createSpy('add');
    component.retry.subscribe(retry);
    component.addRequested.subscribe(add);
    fixture.detectChanges();

    (fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]') as HTMLElement).click();

    component.failed = true;
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-testid="select-user-retry"]') as HTMLElement).click();

    expect(retry).toHaveBeenCalled();
    expect(add).toHaveBeenCalled();
  });
});
