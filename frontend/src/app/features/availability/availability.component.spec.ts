import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {MatDatepickerModule} from '@angular/material/datepicker';
import {MatNativeDateModule} from '@angular/material/core';
import {MatDialog, MatDialogConfig, MatDialogRef} from '@angular/material/dialog';
import {HttpErrorResponse} from '@angular/common/http';
import {BehaviorSubject, Observable, of, Subject, throwError} from 'rxjs';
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
  let activeMemberSubject: BehaviorSubject<ActiveMember | null>;

  const member = (id: number, displayName: string): GroupMember => ({
    id,
    groupId: 1,
    displayName,
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  });

  const activeMember = (id: number, displayName: string, timeZone = 'UTC'): ActiveMember => ({
    id,
    groupId: 1,
    displayName,
    timeZone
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
    endDate: null,
    endDayOfWeek: null,
    timeZone: null,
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

    activeMemberSubject = new BehaviorSubject<ActiveMember | null>(config.active);
    const memberSession = {
      activeMember$: activeMemberSubject.asObservable(),
      currentMember: () => activeMemberSubject.value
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

  function calendarCell(day: number): HTMLElement {
    const cells = Array.from(
      fixture.nativeElement.querySelectorAll('.mat-calendar-body-cell')) as HTMLElement[];
    const cell = cells.find(candidate => {
      const content = candidate.querySelector('.mat-calendar-body-cell-content');
      return (content?.textContent ?? '').trim() === String(day);
    });

    expect(cell).withContext(`calendar cell for day ${day}`).toBeDefined();
    return cell!;
  }

  function clickCalendarDay(day: number): void {
    calendarCell(day).click();
    fixture.detectChanges();
    fixture.detectChanges();
  }

  function pointerTap(day: number, endX = 0, endY = 0): void {
    const cell = calendarCell(day);
    cell.dispatchEvent(new PointerEvent('pointerdown', {
      bubbles: true, button: 0, pointerId: 1, clientX: 100, clientY: 100
    }));
    cell.dispatchEvent(new PointerEvent('pointerup', {
      bubbles: true, button: 0, pointerId: 1, clientX: 100 + endX, clientY: 100 + endY
    }));
    fixture.detectChanges();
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

    expect(byTestId('availability-picker')).not.toBeNull();
    expect(byTestId('availability-calendar')).not.toBeNull();
    expect(byTestId('availability-time-block')).not.toBeNull();
    expect(byTestId('availability-weekly')).not.toBeNull();

    const members = allByTestId('availability-member');
    expect(members.length).toBe(3);

    const alice = members[0];
    expect(alice.querySelector('[data-testid="availability-member-name"]')?.textContent).toContain('Alice');
    expect(alice.querySelector('[data-testid="availability-day-entry"]')?.textContent).toContain('2026-12-24');
    expect(alice.querySelector('[data-testid="availability-block-entry"]')?.textContent).toContain('9:00 AM');

    const bob = members[1];
    expect(bob.querySelector('[data-testid="availability-weekly-entry"]')?.textContent).toContain('Wednesday');

    const carol = members[2];
    expect(carol.querySelector('[data-testid="availability-day-entry"]')?.textContent).toContain('2026-12-26');
  });

  it('renders a legend for Free, Busy and Not set using the calendar colour classes', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    const free = byTestId('availability-legend-free');
    const busy = byTestId('availability-legend-busy');
    const unset = byTestId('availability-legend-unset');

    expect(free?.textContent).toContain('Free');
    expect(busy?.textContent).toContain('Busy');
    expect(unset?.textContent).toContain('Not set');
    expect(free?.querySelector('.availability-swatch-free')).not.toBeNull();
    expect(busy?.querySelector('.availability-swatch-busy')).not.toBeNull();
  });

  it('keeps a day mark after changing month and returning', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    clickCalendarDay(15);
    expect(calendarCell(15).classList.contains('availability-free')).toBeTrue();

    (fixture.nativeElement.querySelector('.mat-calendar-next-button') as HTMLButtonElement).click();
    fixture.detectChanges();
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('.mat-calendar-previous-button') as HTMLButtonElement).click();
    fixture.detectChanges();
    fixture.detectChanges();

    expect(calendarCell(15).classList.contains('availability-free')).toBeTrue();
  });

  it('toggles a day with one pointer tap', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    pointerTap(15);

    expect(availabilityService.create).toHaveBeenCalledTimes(1);
    expect(availabilityService.create).toHaveBeenCalledWith(
      'MyGroup', 1, {kind: 'DAY', status: 'FREE', date: expectedDate(15)});
  });

  it('ignores a pointer drag across the calendar', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    pointerTap(15, 60, 30);

    expect(availabilityService.create).not.toHaveBeenCalled();
  });

  it('tapping a day sends a FREE whole-day entry without any other input', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});

    clickCalendarDay(15);

    expect(availabilityService.create).toHaveBeenCalledWith(
      'MyGroup', 1, {kind: 'DAY', status: 'FREE', date: expectedDate(15)});
    expect(dialog.open).not.toHaveBeenCalled();
  });

  it('colours a tapped day immediately before the write resolves', () => {
    const response = new Subject<AvailabilityEntry>();
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});
    availabilityService.create.and.returnValue(response.asObservable());

    clickCalendarDay(15);

    expect(calendarCell(15).classList.contains('availability-free')).toBeTrue();

    response.next(entry({id: 100, memberId: 1, displayName: 'Alice', date: expectedDate(15)}));
    response.complete();
    fixture.detectChanges();
  });

  it('cycles a day free, busy and cleared with the colour changing each tap', () => {
    const day = expectedDate(15);
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});
    availabilityService.create.and.callFake((_group, _member, body) => of(entry({
      id: 100, memberId: 1, displayName: 'Alice', date: body.date ?? day, status: 'FREE'
    })));
    availabilityService.update.and.callFake((_group, _member, id, body) => of(entry({
      id, memberId: 1, displayName: 'Alice', date: body.date ?? day, status: 'BUSY'
    })));

    clickCalendarDay(15);
    expect(calendarCell(15).classList.contains('availability-free')).toBeTrue();

    clickCalendarDay(15);
    expect(calendarCell(15).classList.contains('availability-busy')).toBeTrue();

    clickCalendarDay(15);
    expect(calendarCell(15).classList.contains('availability-free')).toBeFalse();
    expect(calendarCell(15).classList.contains('availability-busy')).toBeFalse();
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

  it('rolls a tapped day back and shows the error when the write fails', () => {
    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});
    availabilityService.create.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 409,
      error: 'That day already has a whole-day availability entry'
    })));

    clickCalendarDay(15);
    fixture.detectChanges();

    expect(calendarCell(15).classList.contains('availability-free')).toBeFalse();
    expect(byTestId('availability-write-error')?.textContent)
      .toContain('That day already has a whole-day availability entry');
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

  it('shows the tapped day in the group list immediately, before the write resolves', () => {
    const response = new Subject<AvailabilityEntry>();
    const day = expectedDate(15);

    configure({members: [member(1, 'Alice')], active: activeMember(1, 'Alice'), entries: of([])});
    availabilityService.create.and.returnValue(response.asObservable());

    expect(allByTestId('availability-member').length).toBe(0);

    clickCalendarDay(15);

    expect(allByTestId('availability-member').length).toBe(1);
    expect(byTestId('availability-member-name')?.textContent).toContain('Alice');
    expect(byTestId('availability-day-entry')?.textContent).toContain(day);

    response.next(entry({id: 11, memberId: 1, displayName: 'Alice', date: day}));
    response.complete();
    fixture.detectChanges();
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

  it('shows the viewer zone and keeps it when another member is selected', () => {
    configure({
      members: [member(1, 'Alice'), member(2, 'Bob')],
      active: activeMember(1, 'Alice', 'Asia/Tokyo'),
      entries: of([])
    });

    expect(byTestId('availability-zone-note')?.textContent).toContain('Times shown in Asia/Tokyo');
    expect(availabilityService.list).toHaveBeenCalledWith(
      'MyGroup', jasmine.any(Date), jasmine.any(Date), 'Asia/Tokyo');

    selectMember(2);

    expect(byTestId('availability-zone-note')?.textContent).toContain('Times shown in Asia/Tokyo');
    expect(availabilityService.list).toHaveBeenCalledTimes(1);
  });

  it('renders a block returned in the viewer zone as 12-hour start and end times', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice', 'Europe/London'),
      entries: of([
        entry({
          id: 2, memberId: 1, displayName: 'Alice', kind: 'BLOCK', date: '2026-12-25',
          startTime: '14:00:00', endTime: '15:30:00', timeZone: 'Europe/London'
        })
      ])
    });

    const block = byTestId('availability-block-entry')?.textContent ?? '';
    expect(block).toContain('2:00 PM');
    expect(block).toContain('3:30 PM');
  });

  it('renders both dates for a block crossing midnight in the viewer zone', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice', 'Asia/Tokyo'),
      entries: of([
        entry({
          id: 2, memberId: 1, displayName: 'Alice', kind: 'BLOCK', date: '2026-12-28',
          startTime: '23:00:00', endTime: '01:00:00', endDate: '2026-12-29', timeZone: 'Asia/Tokyo'
        })
      ])
    });

    const block = byTestId('availability-block-entry')?.textContent ?? '';
    expect(block).toContain('Mon 11:00 PM – Tue 1:00 AM');
    expect(block).toContain('2026-12-28');
    expect(block).toContain('2026-12-29');
  });

  it('renders a weekly entry with its shifted weekday and times', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice', 'Asia/Tokyo'),
      entries: of([
        entry({
          id: 3, memberId: 1, displayName: 'Alice', kind: 'WEEKLY', date: null,
          dayOfWeek: 2, startTime: '08:00:00', endTime: '09:00:00', timeZone: 'Asia/Tokyo'
        })
      ])
    });

    const weekly = byTestId('availability-weekly-entry')?.textContent ?? '';
    expect(weekly).toContain('Tuesday');
    expect(weekly).toContain('8:00 AM');
    expect(weekly).toContain('9:00 AM');
  });

  it('renders the end weekday for a weekly entry spanning midnight', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice', 'Asia/Tokyo'),
      entries: of([
        entry({
          id: 3, memberId: 1, displayName: 'Alice', kind: 'WEEKLY', date: null,
          dayOfWeek: 2, startTime: '23:00:00', endTime: '01:00:00',
          endDayOfWeek: 3, timeZone: 'Asia/Tokyo'
        })
      ])
    });

    const weekly = byTestId('availability-weekly-entry')?.textContent ?? '';
    expect(weekly).toContain('Tuesday');
    expect(weekly).toContain('Wednesday');
    expect(weekly).toContain('11:00 PM');
    expect(weekly).toContain('1:00 AM');
  });

  it('re-requests and re-renders when the active member zone changes', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice', 'UTC'),
      entries: [
        of([entry({
          id: 2, memberId: 1, displayName: 'Alice', kind: 'BLOCK', date: '2026-12-25',
          startTime: '09:00:00', endTime: '10:00:00', timeZone: 'UTC'
        })]),
        of([entry({
          id: 2, memberId: 1, displayName: 'Alice', kind: 'BLOCK', date: '2026-12-25',
          startTime: '15:00:00', endTime: '16:00:00', timeZone: 'Asia/Tokyo'
        })])
      ]
    });

    expect(byTestId('availability-block-entry')?.textContent).toContain('9:00 AM');
    expect(availabilityService.list.calls.mostRecent().args[3]).toBe('UTC');

    activeMemberSubject.next(activeMember(1, 'Alice', 'Asia/Tokyo'));
    fixture.detectChanges();

    expect(availabilityService.list).toHaveBeenCalledTimes(2);
    expect(availabilityService.list.calls.mostRecent().args[3]).toBe('Asia/Tokyo');
    expect(byTestId('availability-block-entry')?.textContent).toContain('3:00 PM');
    expect(byTestId('availability-zone-note')?.textContent).toContain('Times shown in Asia/Tokyo');
  });

  it('keeps a DAY entry on the same date for any viewer zone', () => {
    configure({
      members: [member(1, 'Alice')],
      active: activeMember(1, 'Alice', 'Asia/Tokyo'),
      entries: [
        of([entry({id: 1, memberId: 1, displayName: 'Alice', kind: 'DAY', date: '2026-12-24'})]),
        of([entry({id: 1, memberId: 1, displayName: 'Alice', kind: 'DAY', date: '2026-12-24'})])
      ]
    });

    expect(byTestId('availability-day-entry')?.textContent).toContain('2026-12-24');

    activeMemberSubject.next(activeMember(1, 'Alice', 'America/New_York'));
    fixture.detectChanges();

    expect(byTestId('availability-day-entry')?.textContent).toContain('2026-12-24');
    expect(availabilityService.list.calls.mostRecent().args[3]).toBe('America/New_York');
  });

  it('posts typed block times unchanged and confirms the acting member when editing another member', () => {
    configure({
      members: [member(1, 'Alice'), member(2, 'Bob')],
      active: activeMember(1, 'Alice', 'Asia/Tokyo'),
      entries: of([]),
      confirm: true
    });

    selectMember(2);
    setInput('block-date', '2026-12-24');
    setInput('block-start', '09:00');
    setInput('block-end', '10:30');
    (byTestId('block-add') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(dialog.open).toHaveBeenCalledTimes(1);
    const options = dialog.open.calls.mostRecent().args[1] as MatDialogConfig<ConfirmAvailabilityDialogData>;
    expect(options.data).toEqual({actingName: 'Alice', targetName: 'Bob'});
    expect(availabilityService.create).toHaveBeenCalledWith('MyGroup', 2, {
      kind: 'BLOCK',
      status: 'FREE',
      date: '2026-12-24',
      startTime: '09:00',
      endTime: '10:30'
    });
  });
});
