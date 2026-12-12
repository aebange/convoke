import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {MatDatepickerModule} from '@angular/material/datepicker';
import {MatNativeDateModule} from '@angular/material/core';
import {MatDialog, MatDialogConfig, MatDialogRef} from '@angular/material/dialog';
import {BehaviorSubject, Observable, of, throwError} from 'rxjs';
import {AvailabilityComponent} from './availability.component';
import {AvailabilityService} from '../../services/availability.service';
import {GroupService} from '../../services/group.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {AvailabilityEntry} from '../../models/availability/availability.models';
import {ActiveMember, GroupDetail, GroupMember} from '../../models/groups/group.models';
import {ConfirmAvailabilityDialogData} from '../../dialogs/confirm-availability-dialog/confirm-availability-dialog.component';

describe('AvailabilityComponent', () => {
  let fixture: ComponentFixture<AvailabilityComponent>;
  let availabilityService: jasmine.SpyObj<AvailabilityService>;
  let groupService: jasmine.SpyObj<GroupService>;
  let dialog: jasmine.SpyObj<MatDialog>;

  const member = (id: number, displayName: string): GroupMember => ({
    id,
    groupId: 1,
    displayName,
    avatar: 'default',
    createdAt: '2026-01-01T00:00:00'
  });

  const activeMember = (id: number, displayName: string): ActiveMember => ({
    id,
    groupId: 1,
    displayName
  });

  const entry = (overrides: Partial<AvailabilityEntry> = {}): AvailabilityEntry => ({
    id: 1,
    memberId: 1,
    displayName: 'Alice',
    kind: 'DAY',
    status: 'FREE',
    date: '2026-12-24',
    dayOfWeek: null,
    startTime: null,
    endTime: null,
    ...overrides
  });

  function expectedDate(day: number): string {
    const now = new Date();
    return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
  }

  function configure(config: {
    members?: GroupMember[];
    active: ActiveMember | null;
    entries: Observable<AvailabilityEntry[]> | Observable<AvailabilityEntry[]>[];
    confirm?: boolean;
    groupName?: string | null;
  }): void {
    availabilityService = jasmine.createSpyObj<AvailabilityService>(
      'AvailabilityService', ['list', 'create', 'update', 'delete']);
    if (Array.isArray(config.entries)) {
      availabilityService.list.and.returnValues(...config.entries);
    } else {
      availabilityService.list.and.returnValue(config.entries);
    }
    availabilityService.create.and.returnValue(of(entry({id: 100})));
    availabilityService.update.and.returnValue(of(entry({id: 100})));
    availabilityService.delete.and.returnValue(of(undefined));

    const members = config.members ?? [];
    groupService = jasmine.createSpyObj<GroupService>('GroupService', ['getGroup']);
    groupService.getGroup.and.returnValue(of({
      id: 1,
      name: 'MyGroup',
      createdAt: '2026-01-01T00:00:00',
      members
    } as GroupDetail));

    const activeMember$ = new BehaviorSubject<ActiveMember | null>(config.active);
    const memberSession = {
      activeMember$: activeMember$.asObservable(),
      currentMember: () => activeMember$.value
    } as unknown as MemberSessionService;

    dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    dialog.open.and.returnValue({
      afterClosed: () => of(config.confirm ?? false)
    } as unknown as MatDialogRef<unknown>);

    const groupName = config.groupName === undefined ? 'MyGroup' : config.groupName;

    TestBed.configureTestingModule({
      declarations: [AvailabilityComponent],
      imports: [CommonModule, NoopAnimationsModule, MatDatepickerModule, MatNativeDateModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {provide: GroupService, useValue: groupService},
        {provide: AuthService, useValue: {claims: () => (groupName === null ? null : {groupName})} as unknown as AuthService},
        {provide: MemberSessionService, useValue: memberSession},
        {provide: MatDialog, useValue: dialog}
      ]
    });

    fixture = TestBed.createComponent(AvailabilityComponent);
    fixture.detectChanges();
  }

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  function allByTestId(testId: string): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll(`[data-testid="${testId}"]`));
  }

  function setInput(testId: string, value: string): void {
    const input = byTestId(testId) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function selectMember(memberId: number): void {
    const select = byTestId('availability-member-select') as HTMLSelectElement;
    select.value = String(memberId);
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function clickCalendarDay(day: number): void {
    const cells = Array.from(
      fixture.nativeElement.querySelectorAll('.mat-calendar-body-cell')) as HTMLButtonElement[];
    const cell = cells.find(candidate => {
      const content = candidate.querySelector('.mat-calendar-body-cell-content');
      return (content?.textContent ?? '').trim() === String(day);
    });

    expect(cell).withContext(`calendar cell for day ${day}`).toBeDefined();
    cell!.click();
    fixture.detectChanges();
  }

  it('renders each member with their day, block and weekly entries', () => {
    configure({
      members: [member(1, 'Alice'), member(2, 'Bob'), member(3, 'Carol')],
      active: activeMember(1, 'Alice'),
      entries: of([
        entry({id: 1, memberId: 1, displayName: 'Alice', kind: 'DAY', date: '2026-12-24'}),
        entry({
          id: 2, memberId: 1, displayName: 'Alice', kind: 'BLOCK', date: '2026-12-25',
          startTime: '09:00', endTime: '12:00'
        }),
        entry({id: 3, memberId: 2, displayName: 'Bob', kind: 'WEEKLY', date: null, dayOfWeek: 3}),
        entry({id: 4, memberId: 3, displayName: 'Carol', kind: 'DAY', date: '2026-12-26'})
      ])
    });

    const members = allByTestId('availability-member');
    expect(members.length).toBe(3);

    const alice = members[0];
    expect(alice.querySelector('[data-testid="availability-member-name"]')?.textContent).toContain('Alice');
    expect(alice.querySelector('[data-testid="availability-day-entry"]')?.textContent).toContain('2026-12-24');
    expect(alice.querySelector('[data-testid="availability-block-entry"]')?.textContent).toContain('09:00');

    const bob = members[1];
    expect(bob.querySelector('[data-testid="availability-weekly-entry"]')?.textContent).toContain('Wednesday');

    const carol = members[2];
    expect(carol.querySelector('[data-testid="availability-day-entry"]')?.textContent).toContain('2026-12-26');
  });

  it('tapping a day sends a FREE whole-day entry without any other input', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    clickCalendarDay(15);

    expect(availabilityService.create).toHaveBeenCalledWith(
      'MyGroup', 1, {kind: 'DAY', status: 'FREE', date: expectedDate(15)});
    expect(dialog.open).not.toHaveBeenCalled();
  });

  it('switches a free whole day to busy', () => {
    const day = expectedDate(15);
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: [of([entry({id: 5, memberId: 1, displayName: 'Alice', kind: 'DAY', date: day, status: 'FREE'})]), of([])]
    });

    clickCalendarDay(15);

    expect(availabilityService.update).toHaveBeenCalledWith(
      'MyGroup', 1, 5, {kind: 'DAY', status: 'BUSY', date: day});
  });

  it('clears a busy whole day', () => {
    const day = expectedDate(15);
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: of([entry({id: 8, memberId: 1, displayName: 'Alice', kind: 'DAY', date: day, status: 'BUSY'})])
    });

    clickCalendarDay(15);

    expect(availabilityService.delete).toHaveBeenCalledWith('MyGroup', 1, 8);
  });

  it('adds a time block only when the range is valid', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    setInput('block-date', '2026-12-24');
    setInput('block-start', '12:00');
    setInput('block-end', '11:00');
    expect((byTestId('block-add') as HTMLButtonElement).disabled).toBeTrue();

    setInput('block-end', '13:00');
    expect((byTestId('block-add') as HTMLButtonElement).disabled).toBeFalse();
    (byTestId('block-add') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(availabilityService.create).toHaveBeenCalledWith('MyGroup', 1, {
      kind: 'BLOCK',
      status: 'FREE',
      date: '2026-12-24',
      startTime: '12:00',
      endTime: '13:00'
    });
  });

  it('toggling a weekday sends a WEEKLY entry', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    (byTestId('weekly-toggle-1') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(availabilityService.create).toHaveBeenCalledWith(
      'MyGroup', 1, {kind: 'WEEKLY', status: 'FREE', dayOfWeek: 1});
  });

  it('sets a weekly time range from the optional inputs', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: of([entry({id: 7, kind: 'WEEKLY', date: null, dayOfWeek: 1})])
    });

    setInput('weekly-start-1', '09:00');
    setInput('weekly-end-1', '12:00');
    (byTestId('weekly-apply-1') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(availabilityService.update).toHaveBeenCalledWith('MyGroup', 1, 7, {
      kind: 'WEEKLY',
      status: 'FREE',
      dayOfWeek: 1,
      startTime: '09:00',
      endTime: '12:00'
    });
  });

  it('disables the weekly time apply until the range is valid', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: of([entry({id: 7, kind: 'WEEKLY', date: null, dayOfWeek: 1})])
    });

    setInput('weekly-start-1', '09:00');
    expect((byTestId('weekly-apply-1') as HTMLButtonElement).disabled).toBeTrue();

    setInput('weekly-end-1', '08:00');
    expect((byTestId('weekly-apply-1') as HTMLButtonElement).disabled).toBeTrue();

    setInput('weekly-end-1', '10:00');
    expect((byTestId('weekly-apply-1') as HTMLButtonElement).disabled).toBeFalse();
  });

  it('resets a weekly time range to all day when both times are empty', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: of([entry({id: 7, kind: 'WEEKLY', date: null, dayOfWeek: 1, startTime: '09:00', endTime: '12:00'})])
    });

    expect((byTestId('weekly-apply-1') as HTMLButtonElement).disabled).toBeFalse();
    (byTestId('weekly-apply-1') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(availabilityService.update).toHaveBeenCalledWith('MyGroup', 1, 7, {
      kind: 'WEEKLY',
      status: 'FREE',
      dayOfWeek: 1,
      startTime: null,
      endTime: null
    });
  });

  it('clears weekly time inputs when switching members', () => {
    configure({
      members: [member(1, 'Alice'), member(2, 'Bob')],
      active: activeMember(1, 'Alice'),
      entries: of([
        entry({id: 7, kind: 'WEEKLY', date: null, dayOfWeek: 1, memberId: 1, displayName: 'Alice'}),
        entry({id: 8, kind: 'WEEKLY', date: null, dayOfWeek: 1, memberId: 2, displayName: 'Bob'})
      ])
    });

    setInput('weekly-start-1', '09:00');
    expect((byTestId('weekly-start-1') as HTMLInputElement).value).toBe('09:00');

    selectMember(2);

    expect((byTestId('weekly-start-1') as HTMLInputElement).value).toBe('');
    expect((byTestId('weekly-end-1') as HTMLInputElement).value).toBe('');
  });

  it('toggling an active weekday off deletes it', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: of([entry({id: 7, kind: 'WEEKLY', date: null, dayOfWeek: 1})])
    });

    (byTestId('weekly-toggle-1') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(availabilityService.delete).toHaveBeenCalledWith('MyGroup', 1, 7);
  });

  it('asks for confirmation before editing another member and sends on confirm', () => {
    configure({
      members: [member(1, 'Alice'), member(2, 'Bob')],
      active: activeMember(1, 'Alice'),
      entries: of([]),
      confirm: true
    });

    selectMember(2);
    clickCalendarDay(15);

    expect(dialog.open).toHaveBeenCalledTimes(1);
    const options = dialog.open.calls.mostRecent().args[1] as MatDialogConfig<ConfirmAvailabilityDialogData>;
    expect(options.data).toEqual({actingName: 'Alice', targetName: 'Bob'});
    expect(availabilityService.create).toHaveBeenCalledWith(
      'MyGroup', 2, {kind: 'DAY', status: 'FREE', date: expectedDate(15)});
  });

  it('sends nothing when editing another member and cancelling the confirmation', () => {
    configure({
      members: [member(1, 'Alice'), member(2, 'Bob')],
      active: activeMember(1, 'Alice'),
      entries: of([]),
      confirm: false
    });

    selectMember(2);
    clickCalendarDay(15);

    expect(dialog.open).toHaveBeenCalledTimes(1);
    expect(availabilityService.create).not.toHaveBeenCalled();
    expect(availabilityService.update).not.toHaveBeenCalled();
    expect(availabilityService.delete).not.toHaveBeenCalled();
  });

  it('re-renders the group list from the service after a write', () => {
    const day = expectedDate(15);
    const saved = entry({id: 11, memberId: 1, displayName: 'Alice', kind: 'DAY', date: day});

    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: [of([]), of([saved])]
    });

    expect(allByTestId('availability-member').length).toBe(0);

    clickCalendarDay(15);
    fixture.detectChanges();

    expect(allByTestId('availability-member').length).toBe(1);
    expect(byTestId('availability-member-name')?.textContent).toContain('Alice');
    expect(byTestId('availability-day-entry')?.textContent).toContain(day);
  });

  it('shows a friendly empty state when nobody has availability', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    expect(byTestId('availability-empty')).not.toBeNull();
  });

  it('shows an error state when loading fails', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: throwError(() => new Error('boom'))
    });

    expect(byTestId('availability-error')).not.toBeNull();
  });

  it('retries a failed load through the async state stream', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: [
        throwError(() => new Error('boom')),
        of([entry({id: 3, memberId: 1, displayName: 'Alice'})])
      ]
    });

    expect(byTestId('availability-error')).not.toBeNull();

    ((byTestId('availability-error') as HTMLElement).querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(byTestId('availability-error')).toBeNull();
    expect(allByTestId('availability-member').length).toBe(1);
  });

  it('shows an error state when the token has no group name', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice'),
      entries: of([]),
      groupName: null
    });

    expect(byTestId('availability-error')).not.toBeNull();
  });
});
