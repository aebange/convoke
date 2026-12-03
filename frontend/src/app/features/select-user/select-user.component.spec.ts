import {ComponentFixture, TestBed} from '@angular/core/testing';
import {HttpErrorResponse} from '@angular/common/http';
import {FormsModule, ReactiveFormsModule} from '@angular/forms';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, throwError} from 'rxjs';
import {SelectUserComponent} from './select-user.component';
import {MobileSelectUserComponent} from './mobile-select-user/mobile-select-user.component';
import {PcSelectUserComponent} from './pc-select-user/pc-select-user.component';
import {PaginationPipe} from '../../pipes/pagination.pipe';
import {GroupService} from '../../services/group.service';
import {AuthService} from '../../services/auth.service';
import {GroupDetail, GroupMember} from '../../models/groups/group.models';

describe('SelectUserComponent', () => {
  const originalWidth = window.innerWidth;

  let fixture: ComponentFixture<SelectUserComponent>;
  let getGroup: jasmine.Spy;
  let createMember: jasmine.Spy;

  const zoe: GroupMember = {
    id: 41,
    groupId: 7,
    displayName: 'Zoe',
    avatar: 'default',
    createdAt: '2026-01-01T00:00:00'
  };

  const sam: GroupMember = {
    id: 42,
    groupId: 7,
    displayName: 'Sam',
    avatar: 'default',
    createdAt: '2026-01-01T00:00:00'
  };

  function groupDetail(members: GroupMember[]): GroupDetail {
    return {
      id: 7,
      name: 'My Group',
      createdAt: '2026-01-01T00:00:00',
      members
    };
  }

  beforeEach(async () => {
    window.innerWidth = 1280;
    getGroup = jasmine.createSpy('getGroup').and.returnValue(of(groupDetail([zoe, sam])));
    createMember = jasmine.createSpy('createMember').and.returnValue(of(sam));

    await TestBed.configureTestingModule({
      declarations: [
        SelectUserComponent,
        MobileSelectUserComponent,
        PcSelectUserComponent,
        PaginationPipe
      ],
      imports: [FormsModule, ReactiveFormsModule, NoopAnimationsModule],
      providers: [
        {
          provide: GroupService,
          useValue: {getGroup, createMember, createGroup: jasmine.createSpy('createGroup')}
        },
        {
          provide: AuthService,
          useValue: {claims: () => ({groupName: 'My Group'})}
        }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(SelectUserComponent);
  });

  afterEach(() => {
    window.innerWidth = originalWidth;
  });

  function render(): void {
    fixture.detectChanges();
    fixture.detectChanges();
  }

  function click(testId: string): void {
    (fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement).click();
    fixture.detectChanges();
  }

  function typeMemberName(name: string): void {
    const input = fixture.nativeElement.querySelector('[data-testid="create-member-name"]') as HTMLInputElement;
    input.value = name;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('loads the real roster for the authenticated group and renders both members', () => {
    render();

    expect(getGroup).toHaveBeenCalledWith('My Group');
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Zoe');
    expect(text).toContain('Sam');
    expect(text).not.toContain('Andrew');
  });

  it('updates the confirmation when a different rendered member is selected', () => {
    render();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();
    fixture.detectChanges();

    let confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Zoe");

    (memberCards[1] as HTMLElement).click();
    fixture.detectChanges();

    confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Sam");
  });

  it('renders the service roster in the mobile view', () => {
    window.innerWidth = 500;
    window.dispatchEvent(new Event('resize'));
    render();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Zoe');
    expect(text).toContain('Sam');
    expect(fixture.nativeElement.querySelector('app-mobile-select-user')).not.toBeNull();
  });

  it('shows a roster failure and retries into the empty state', () => {
    getGroup.and.returnValue(throwError(() => new HttpErrorResponse({status: 500})));
    render();

    expect(fixture.nativeElement.querySelector('[data-testid="select-user-error"]')).not.toBeNull();

    getGroup.and.returnValue(of(groupDetail([])));
    click('select-user-retry');
    render();

    expect(fixture.nativeElement.querySelector('[data-testid="select-user-empty"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]')).not.toBeNull();
  });

  it('stages a draft and shows confirmation without creating or reloading', () => {
    render();

    click('select-user-add-member');
    typeMemberName('  Taylor  ');
    click('create-member-submit');

    expect(createMember).not.toHaveBeenCalled();
    expect(getGroup.calls.count()).toBe(1);
    const confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Taylor");
  });

  it('discards a draft when Back is chosen and leaves the roster unchanged', () => {
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    click('create-member-submit');
    click('select-user-back');
    render();

    expect(createMember).not.toHaveBeenCalled();
    expect(getGroup.calls.count()).toBe(1);
    const text = fixture.nativeElement.textContent as string;
    expect(text).not.toContain('Taylor');
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]')).not.toBeNull();
  });

  it('discards a draft when Cancel is chosen from the Add step', () => {
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    click('create-member-cancel');
    render();

    expect(createMember).not.toHaveBeenCalled();
    expect(getGroup.calls.count()).toBe(1);
    const text = fixture.nativeElement.textContent as string;
    expect(text).not.toContain('Taylor');
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]')).not.toBeNull();
  });

  it('does not create anything when Back is chosen after selecting an existing member', () => {
    render();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();
    fixture.detectChanges();
    click('select-user-back');
    render();

    expect(createMember).not.toHaveBeenCalled();
    expect(getGroup.calls.count()).toBe(1);
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-add-member"]')).not.toBeNull();
  });

  it('rejects a name already present in the loaded roster without creating a member', () => {
    render();

    click('select-user-add-member');
    typeMemberName('zoe');
    click('create-member-submit');

    const error = fixture.nativeElement.querySelector('[data-testid="create-member-error"]');
    expect(error.textContent).toContain('Member names must be unique');
    expect(createMember).not.toHaveBeenCalled();
    expect(getGroup.calls.count()).toBe(1);
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]')).toBeNull();
  });

  it('shows a validation message when submitting an empty name', () => {
    render();

    click('select-user-add-member');
    click('create-member-submit');

    const error = fixture.nativeElement.querySelector('[data-testid="create-member-name-error"]');
    expect(error.textContent).toContain('Enter a member name.');
    expect(createMember).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]')).toBeNull();
  });
});
