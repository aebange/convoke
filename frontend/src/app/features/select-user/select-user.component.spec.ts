import {ComponentFixture, TestBed} from '@angular/core/testing';
import {HttpErrorResponse} from '@angular/common/http';
import {FormsModule, ReactiveFormsModule} from '@angular/forms';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {Router} from '@angular/router';
import {of, Subject, throwError} from 'rxjs';
import {SelectUserComponent} from './select-user.component';
import {MobileSelectUserComponent} from './mobile-select-user/mobile-select-user.component';
import {PcSelectUserComponent} from './pc-select-user/pc-select-user.component';
import {PaginationPipe} from '../../pipes/pagination.pipe';
import {GroupService} from '../../services/group.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService, MEMBER_KEY} from '../../services/member-session.service';
import {ActiveMember, GroupDetail, GroupMember} from '../../models/groups/group.models';

describe('SelectUserComponent', () => {
  const originalWidth = window.innerWidth;

  let fixture: ComponentFixture<SelectUserComponent>;
  let getGroup: jasmine.Spy;
  let createMember: jasmine.Spy;
  let router: jasmine.SpyObj<Router>;
  let memberSessionService: MemberSessionService;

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

  function groupDetail(members: GroupMember[]): GroupDetail {
    return {
      id: 7,
      name: 'My Group',
      createdAt: '2026-01-01T00:00:00',
      members
    };
  }

  beforeEach(async () => {
    localStorage.clear();
    window.innerWidth = 1280;
    getGroup = jasmine.createSpy('getGroup').and.returnValue(of(groupDetail([zoe, sam])));
    createMember = jasmine.createSpy('createMember').and.returnValue(of(sam));
    router = jasmine.createSpyObj<Router>('Router', ['navigate']);
    router.navigate.and.returnValue(Promise.resolve(true));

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
          useValue: {claims: () => ({groupName: 'My Group'}), groupId: () => 7}
        },
        {provide: Router, useValue: router}
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(SelectUserComponent);
    memberSessionService = TestBed.inject(MemberSessionService);
  });

  afterEach(() => {
    localStorage.clear();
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

  function selectTimeZone(zone: string): void {
    const select = fixture.nativeElement.querySelector('[data-testid="create-member-timezone"]') as HTMLSelectElement;
    expect(select).not.toBeNull();
    select.value = zone;
    select.dispatchEvent(new Event('change'));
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
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-roster-step"]')).toBeNull();

    click('select-user-back');
    (fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]')[1] as HTMLElement).click();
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
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-roster-step"]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="add-member-panel"]')).not.toBeNull();
    typeMemberName('  Taylor  ');
    click('create-member-submit');

    expect(createMember).not.toHaveBeenCalled();
    expect(getGroup.calls.count()).toBe(1);
    const confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Taylor");
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-roster-step"]')).toBeNull();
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

  it('continues with an existing member without creating one', async () => {
    render();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(createMember).not.toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events']);
    const activeMembers: Array<ActiveMember | null> = [];
    memberSessionService.activeMember$.subscribe(member => activeMembers.push(member));
    expect(activeMembers[activeMembers.length - 1]).toEqual({
      id: zoe.id,
      groupId: zoe.groupId,
      displayName: zoe.displayName,
      timeZone: zoe.timeZone
    });
  });

  it('stores the selected member id and display name after Continue', async () => {
    render();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();

    const raw = localStorage.getItem(MEMBER_KEY);
    expect(raw).not.toBeNull();
    const stored = JSON.parse(raw as string);
    expect(stored.id).toBe(zoe.id);
    expect(stored.groupId).toBe(zoe.groupId);
    expect(stored.displayName).toBe('Zoe');
    expect(stored.timeZone).toBe(zoe.timeZone);
  });

  it('commits a draft on Continue, activates it, refreshes, and navigates', async () => {
    let roster = [zoe];
    getGroup.and.callFake(() => of(groupDetail(roster)));
    createMember.and.callFake(() => {
      roster = [...roster, sam];
      return of(sam);
    });
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    selectTimeZone('Europe/London');
    click('create-member-submit');
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(createMember).toHaveBeenCalledWith('My Group', {displayName: 'Taylor', timeZone: 'Europe/London'});
    expect(createMember.calls.count()).toBe(1);
    expect(getGroup.calls.count()).toBe(2);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events']);
    const activeMembers: Array<ActiveMember | null> = [];
    memberSessionService.activeMember$.subscribe(member => activeMembers.push(member));
    expect(activeMembers[activeMembers.length - 1]).toEqual({
      id: sam.id,
      groupId: sam.groupId,
      displayName: sam.displayName,
      timeZone: sam.timeZone
    });
  });

  it('ignores selection changes while a commit is in flight', async () => {
    window.innerWidth = 500;
    window.dispatchEvent(new Event('resize'));
    const createResponse$ = new Subject<GroupMember>();
    createMember.and.returnValue(createResponse$.asObservable());
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    click('create-member-submit');
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();
    fixture.detectChanges();

    expect(createMember.calls.count()).toBe(1);
    let confirmation = fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]');
    expect(confirmation.textContent).toContain("I'm Taylor");

    createResponse$.next(sam);
    createResponse$.complete();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events']);
    const activeMembers: Array<ActiveMember | null> = [];
    memberSessionService.activeMember$.subscribe(member => activeMembers.push(member));
    expect(activeMembers[activeMembers.length - 1]).toEqual({
      id: sam.id,
      groupId: sam.groupId,
      displayName: sam.displayName,
      timeZone: sam.timeZone
    });
  });

  it('shows a generic server error and retries the preserved draft', async () => {
    createMember.and.returnValues(
      throwError(() => new HttpErrorResponse({status: 500, error: 'boom'})),
      of(sam)
    );
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    click('create-member-submit');
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();

    let error = fixture.nativeElement.querySelector('[data-testid="select-user-commit-error"]');
    expect(error.textContent).toContain('Unable to add member. Please try again.');
    expect(router.navigate).not.toHaveBeenCalled();
    expect(createMember.calls.count()).toBe(1);

    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(createMember.calls.count()).toBe(2);
    expect(router.navigate).toHaveBeenCalledWith(['/page', 7, 'events']);
  });

  it('shows a commit error and stays on confirmation without navigating', () => {
    createMember.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 400,
      error: 'Member names must be unique'
    })));
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    click('create-member-submit');
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();

    const error = fixture.nativeElement.querySelector('[data-testid="select-user-commit-error"]');
    expect(error.textContent).toContain('Member names must be unique');
    expect(router.navigate).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]')).not.toBeNull();
  });

  it('returns from the mobile confirmation step to the roster on Back', () => {
    window.innerWidth = 500;
    window.dispatchEvent(new Event('resize'));
    render();

    const memberCards = fixture.nativeElement.querySelectorAll('[data-testid="select-user-member"]');
    (memberCards[0] as HTMLElement).click();
    fixture.detectChanges();

    let confirmStep = fixture.nativeElement.querySelector('[data-testid="select-user-confirm-step"]');
    expect(confirmStep.classList.contains('translate-x-0')).toBeTrue();

    click('select-user-back');
    render();

    confirmStep = fixture.nativeElement.querySelector('[data-testid="select-user-confirm-step"]');
    const rosterStep = fixture.nativeElement.querySelector('[data-testid="select-user-roster-step"]');
    expect(rosterStep.classList.contains('translate-x-0')).toBeTrue();
    expect(confirmStep.classList.contains('translate-x-0')).toBeFalse();
    expect(getGroup.calls.count()).toBe(1);
  });

  it('renders commit errors on the mobile confirmation step', () => {
    window.innerWidth = 500;
    window.dispatchEvent(new Event('resize'));
    createMember.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 400,
      error: 'Member names must be unique'
    })));
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    click('create-member-submit');
    (fixture.nativeElement.querySelector('[data-testid="select-user-confirm"]') as HTMLElement).click();
    fixture.detectChanges();

    const error = fixture.nativeElement.querySelector('[data-testid="select-user-commit-error"]');
    expect(error.textContent).toContain('Member names must be unique');
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('shows a validation message when submitting without a timezone', () => {
    render();

    click('select-user-add-member');
    typeMemberName('Taylor');
    selectTimeZone('');
    click('create-member-submit');

    const error = fixture.nativeElement.querySelector('[data-testid="create-member-timezone-error"]');
    expect(error.textContent).toContain('Choose a time zone.');
    expect(createMember).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[data-testid="select-user-confirmation-name"]')).toBeNull();
  });

  it('shows a validation message when submitting a whitespace-only name', () => {
    render();

    click('select-user-add-member');
    typeMemberName('   ');
    click('create-member-submit');

    const error = fixture.nativeElement.querySelector('[data-testid="create-member-name-error"]');
    expect(error.textContent).toContain('Enter a member name.');
    expect(createMember).not.toHaveBeenCalled();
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
