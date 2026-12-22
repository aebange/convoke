import {ComponentFixture, TestBed} from '@angular/core/testing';
import {PcSelectUserComponent} from './pc-select-user.component';
import {GroupMember} from '../../../models/groups/group.models';

describe('PcSelectUserComponent', () => {
  let fixture: ComponentFixture<PcSelectUserComponent>;
  let component: PcSelectUserComponent;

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
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      declarations: [PcSelectUserComponent]
    }).compileComponents();

    fixture = TestBed.createComponent(PcSelectUserComponent);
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

  it('emits the selected member and shows the real name in the confirmation', () => {
    const selected = jasmine.createSpy('selected');
    component.memberSelected.subscribe(selected);
    component.members = [zoe, sam];
    fixture.detectChanges();

    (fixture.nativeElement.querySelector('[data-testid="select-user-member"]') as HTMLElement).click();
    expect(selected).toHaveBeenCalledWith(zoe);

    const back = jasmine.createSpy('back');
    component.back.subscribe(back);
    component.selectedMember = zoe;
    component.step = 'confirm';
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-testid="select-user-roster-step"]')).toBeNull();
    const confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Zoe");

    (fixture.nativeElement.querySelector('[data-testid="select-user-back"]') as HTMLElement).click();
    expect(back).toHaveBeenCalled();
  });

  it('shows empty, loading, and failure states with add available for an empty roster', () => {
    component.members = [];
    component.loading = true;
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

  it('renders avatar values as a neutral presentation, not inline CSS', () => {
    component.members = [zoe];
    fixture.detectChanges();

    const avatar = fixture.nativeElement.querySelector('[data-testid="select-user-member-avatar"]');
    expect(avatar.getAttribute('style')).toBeFalsy();
  });

  it('emits add-member and retry requests', () => {
    const add = jasmine.createSpy('add');
    const retry = jasmine.createSpy('retry');
    component.addRequested.subscribe(add);
    component.retry.subscribe(retry);
    fixture.detectChanges();

    (fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]') as HTMLElement).click();

    component.failed = true;
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-testid="select-user-retry"]') as HTMLElement).click();

    expect(add).toHaveBeenCalled();
    expect(retry).toHaveBeenCalled();
  });
});
