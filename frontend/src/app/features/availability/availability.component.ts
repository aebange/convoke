import {Component, DestroyRef, ViewChild} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {HttpErrorResponse} from '@angular/common/http';
import {MatDialog} from '@angular/material/dialog';
import {MatCalendar} from '@angular/material/datepicker';
import {BehaviorSubject, combineLatest, forkJoin, Observable, of} from 'rxjs';
import {catchError, distinctUntilChanged, map, startWith, switchMap, take} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {AvailabilityService} from '../../services/availability.service';
import {GroupService} from '../../services/group.service';
import {MemberSessionService} from '../../services/member-session.service';
import {ActiveMember} from '../../models/groups/group.models';
import {formatClockTime} from '../../utilities/event-time';
import {browserTimeZone} from '../../utilities/timezones';
import {
  AvailabilityEntry,
  AvailabilityStatus,
  SaveAvailability
} from '../../models/availability/availability.models';
import {
  ConfirmAvailabilityDialogComponent,
  ConfirmAvailabilityDialogData
} from '../../dialogs/confirm-availability-dialog/confirm-availability-dialog.component';

export interface AvailabilityMemberOption {
  id: number;
  displayName: string;
}

export interface MemberAvailability {
  memberId: number;
  displayName: string;
  weekly: AvailabilityEntry[];
  days: AvailabilityEntry[];
  blocks: AvailabilityEntry[];
}

export interface WeekdayOption {
  iso: number;
  label: string;
}

export interface AvailabilityView {
  members: AvailabilityMemberOption[];
  groupedMembers: MemberAvailability[];
  selectedMember: AvailabilityMemberOption | null;
  selectedEntries: AvailabilityEntry[];
  isEditingOther: boolean;
  dateClass: (date: Date) => string;
  dateFilter: () => boolean;
  weekdays: WeekdayOption[];
  minDate: Date;
  maxDate: Date;
  loading: boolean;
  failed: boolean;
  viewerZone: string;
}

interface AvailabilityData {
  members: AvailabilityMemberOption[];
  entries: AvailabilityEntry[];
  loading: boolean;
  failed: boolean;
  viewerZone: string;
}

const WEEKDAYS: WeekdayOption[] = [
  {iso: 1, label: 'Mon'},
  {iso: 2, label: 'Tue'},
  {iso: 3, label: 'Wed'},
  {iso: 4, label: 'Thu'},
  {iso: 5, label: 'Fri'},
  {iso: 6, label: 'Sat'},
  {iso: 7, label: 'Sun'}
];

@Component({
  selector: 'app-availability',
  templateUrl: './availability.component.html',
  styleUrls: ['./availability.component.scss']
})
export class AvailabilityComponent {

  public readonly view$: Observable<AvailabilityView>;

  public blockDate = '';
  public blockStart = '';
  public blockEnd = '';
  public weeklyStart: Record<number, string> = {};
  public weeklyEnd: Record<number, string> = {};
  public writeError: string | null = null;
  public writeInFlight = false;

  @ViewChild(MatCalendar)
  private calendar?: MatCalendar<Date>;

  private readonly reloadRequests$ = new BehaviorSubject<boolean>(true);
  private readonly selectedMemberId$ = new BehaviorSubject<number | null>(null);
  private readonly viewerZone$: Observable<string>;
  private readonly stateSubject = new BehaviorSubject<AvailabilityData>({
    members: [],
    entries: [],
    loading: true,
    failed: false,
    viewerZone: browserTimeZone()
  });
  private readonly range = availabilityRange();
  private nextTempId = -1;
  private pendingDayWrite = false;
  private reloadSkipped = false;
  private pointerStart: {x: number; y: number; pointerId: number; date: Date} | null = null;
  private suppressNextSelection = false;

  public constructor(
    private availabilityService: AvailabilityService,
    private groupService: GroupService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService,
    private dialog: MatDialog,
    private destroyRef: DestroyRef
  ) {
    this.viewerZone$ = this.memberSessionService.activeMember$.pipe(
      map(activeMember => activeMember?.timeZone ?? browserTimeZone()),
      distinctUntilChanged()
    );
    combineLatest([this.reloadRequests$, this.viewerZone$]).pipe(
      switchMap(([showLoading, viewerZone]) => this.requestData(showLoading, viewerZone)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(data => {
      if (this.pendingDayWrite) {
        this.reloadSkipped = true;
        return;
      }
      if (this.writeInFlight) {
        return;
      }
      this.stateSubject.next(data);
    });

    this.view$ = combineLatest([
      this.stateSubject,
      this.selectedMemberId$,
      this.memberSessionService.activeMember$
    ]).pipe(
      map(([data, selectedId, activeMember]) => buildView(data, selectedId, activeMember, this.range))
    );
  }

  public retry(): void {
    this.reloadRequests$.next(true);
  }

  public onMemberSelected(event: Event): void {
    const memberId = Number((event.target as HTMLSelectElement).value);
    if (Number.isFinite(memberId)) {
      this.weeklyStart = {};
      this.weeklyEnd = {};
      this.selectedMemberId$.next(memberId);
    }
  }

  public onDaySelected(date: Date | null, state: AvailabilityView): void {
    if (!date) {
      return;
    }
    if (this.suppressNextSelection) {
      this.suppressNextSelection = false;
      return;
    }

    this.toggleDay(date, state);
  }

  // Material replaces the date cells when a cell gains focus, so the click event after a
  // first tap is never delivered. Treat a short press without movement as the tap instead.
  public onCalendarPointerDown(event: PointerEvent): void {
    if (event.button !== 0 || !this.calendar) {
      return;
    }

    const cell = (event.target as HTMLElement)?.closest?.('.mat-calendar-body-cell') as HTMLElement | null;
    if (!cell || cell.classList.contains('mat-calendar-body-disabled')) {
      return;
    }

    const day = Number((cell.querySelector('.mat-calendar-body-cell-content')?.textContent ?? '').trim());
    const active = this.calendar.activeDate;
    if (!Number.isInteger(day) || day < 1 || !active) {
      return;
    }

    // Keeps the tap from focusing the cell, whose focus-state background would cover the
    // availability colour. Keyboard focus is unaffected.
    event.preventDefault();

    this.pointerStart = {
      x: event.clientX,
      y: event.clientY,
      pointerId: event.pointerId,
      date: new Date(active.getFullYear(), active.getMonth(), day)
    };
  }

  public onCalendarPointerUp(event: PointerEvent): void {
    const start = this.pointerStart;
    this.pointerStart = null;
    if (!start || start.pointerId !== event.pointerId || event.button !== 0) {
      return;
    }
    if (Math.hypot(event.clientX - start.x, event.clientY - start.y) > 10) {
      return;
    }

    this.suppressNextSelection = true;
    setTimeout(() => {
      this.suppressNextSelection = false;
    }, 500);
    this.toggleDay(start.date, this.currentView());
  }

  public onCalendarPointerCancel(): void {
    this.pointerStart = null;
  }

  public onBlockDate(event: Event): void {
    this.blockDate = inputValue(event);
  }

  public onBlockStart(event: Event): void {
    this.blockStart = inputValue(event);
  }

  public onBlockEnd(event: Event): void {
    this.blockEnd = inputValue(event);
  }

  public get blockValid(): boolean {
    return this.blockDate.length > 0
      && this.blockStart.length > 0
      && this.blockEnd.length > 0
      && this.blockEnd > this.blockStart;
  }

  public addTimeBlock(state: AvailabilityView): void {
    if (!state.selectedMember || !this.blockValid) {
      return;
    }

    const groupName = this.groupName();
    if (!groupName) {
      return;
    }

    const memberId = state.selectedMember.id;
    const body: SaveAvailability = {
      kind: 'BLOCK',
      status: 'FREE',
      date: this.blockDate,
      startTime: this.blockStart,
      endTime: this.blockEnd
    };

    this.confirmThenRun(state, () => this.availabilityService.create(groupName, memberId, body), () => {
      this.blockStart = '';
      this.blockEnd = '';
    });
  }

  public weeklyEntry(state: AvailabilityView, iso: number): AvailabilityEntry | null {
    return state.selectedEntries.find(entry => entry.kind === 'WEEKLY' && entry.dayOfWeek === iso) ?? null;
  }

  public toggleWeekly(iso: number, state: AvailabilityView): void {
    if (!state.selectedMember) {
      return;
    }

    const groupName = this.groupName();
    if (!groupName) {
      return;
    }

    const memberId = state.selectedMember.id;
    const existing = this.weeklyEntry(state, iso);

    if (!existing) {
      this.confirmThenRun(state, () => this.availabilityService.create(
        groupName, memberId, {kind: 'WEEKLY', status: 'FREE', dayOfWeek: iso}));
    } else {
      this.confirmThenRun(state, () => this.availabilityService.delete(groupName, memberId, existing.id));
    }
  }

  public onWeeklyStart(iso: number, event: Event): void {
    this.weeklyStart = {...this.weeklyStart, [iso]: inputValue(event)};
  }

  public onWeeklyEnd(iso: number, event: Event): void {
    this.weeklyEnd = {...this.weeklyEnd, [iso]: inputValue(event)};
  }

  public weeklyTimesValid(iso: number): boolean {
    const start = this.weeklyStart[iso] ?? '';
    const end = this.weeklyEnd[iso] ?? '';
    if (!start && !end) {
      return true;
    }
    return start.length > 0 && end.length > 0 && end > start;
  }

  public applyWeeklyTimes(iso: number, state: AvailabilityView): void {
    if (!state.selectedMember || !this.weeklyTimesValid(iso)) {
      return;
    }

    const entry = this.weeklyEntry(state, iso);
    const groupName = this.groupName();
    if (!entry || !groupName) {
      return;
    }

    const start = this.weeklyStart[iso] || null;
    const end = this.weeklyEnd[iso] || null;
    const body: SaveAvailability = {
      kind: 'WEEKLY',
      status: entry.status,
      dayOfWeek: iso,
      startTime: start,
      endTime: end
    };

    this.confirmThenRun(state, () => this.availabilityService.update(
      groupName, state.selectedMember!.id, entry.id, body));
  }

  public timeRange(entry: AvailabilityEntry): string {
    if (!entry.startTime || !entry.endTime) {
      return 'all day';
    }
    const start = shortTime(entry.startTime);
    const end = shortTime(entry.endTime);
    if (entry.kind === 'BLOCK' && entry.endDate) {
      return `${shortWeekdayForDate(entry.date)} ${start} – ${shortWeekdayForDate(entry.endDate)} ${end}`;
    }
    if (entry.kind === 'WEEKLY' && entry.endDayOfWeek != null) {
      return `${start} – ${this.weekdayLabel(entry.endDayOfWeek)} ${end}`;
    }
    return `${start} – ${end}`;
  }

  public statusLabel(status: AvailabilityStatus): string {
    return status === 'BUSY' ? 'Busy' : 'Free';
  }

  public weekdayLabel(dayOfWeek: number | null): string {
    if (dayOfWeek === null || dayOfWeek < 1 || dayOfWeek > 7) {
      return '';
    }
    const labels = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
    return labels[dayOfWeek - 1];
  }

  public trackByMemberId(_index: number, member: MemberAvailability): number {
    return member.memberId;
  }

  public trackByEntryId(_index: number, entry: AvailabilityEntry): number {
    return entry.id;
  }

  public trackByWeekday(_index: number, day: WeekdayOption): number {
    return day.iso;
  }

  private requestData(showLoading: boolean, viewerZone: string): Observable<AvailabilityData> {
    const groupName = this.groupName();
    if (!groupName) {
      return of({members: [], entries: [], loading: false, failed: true, viewerZone});
    }

    const loaded$ = forkJoin({
      group: this.groupService.getGroup(groupName),
      entries: this.availabilityService.list(groupName, this.range.minDate, this.range.maxDate, viewerZone)
    }).pipe(
      map(({group, entries}) => ({
        members: (group.members ?? []).map(member => ({id: member.id, displayName: member.displayName})),
        entries,
        loading: false,
        failed: false,
        viewerZone
      })),
      catchError(() => of({members: [], entries: [], loading: false, failed: true, viewerZone}))
    );

    return showLoading
      ? loaded$.pipe(startWith({members: [], entries: [], loading: true, failed: false, viewerZone}))
      : loaded$;
  }

  private confirmThenRun(state: AvailabilityView,
                         action: () => Observable<unknown>,
                         onSuccess?: () => void): void {
    if (this.writeInFlight) {
      return;
    }
    if (!state.isEditingOther || !state.selectedMember) {
      this.runWrite(action, onSuccess);
      return;
    }

    this.confirmWith(state, () => this.runWrite(action, onSuccess));
  }

  private toggleDay(date: Date, state: AvailabilityView): void {
    if (!state.selectedMember || this.writeInFlight) {
      return;
    }

    const memberId = state.selectedMember.id;
    const displayName = state.selectedMember.displayName;
    const key = localDateKey(date);
    const run = () => this.performDayToggle(memberId, displayName, key);

    if (!state.isEditingOther) {
      run();
      return;
    }

    this.confirmWith(state, run);
  }

  private currentView(): AvailabilityView {
    return buildView(
      this.stateSubject.value,
      this.selectedMemberId$.value,
      this.memberSessionService.currentMember(),
      this.range
    );
  }

  private confirmWith(state: AvailabilityView, run: () => void): void {
    if (!state.selectedMember) {
      return;
    }

    const actingName = this.memberSessionService.currentMember()?.displayName ?? 'your group';
    const data: ConfirmAvailabilityDialogData = {
      actingName,
      targetName: state.selectedMember.displayName
    };
    const dialogRef = this.dialog.open<ConfirmAvailabilityDialogComponent, ConfirmAvailabilityDialogData, boolean>(
      ConfirmAvailabilityDialogComponent,
      {data, width: '90vw', maxWidth: '28rem'}
    );

    dialogRef.afterClosed().pipe(take(1)).subscribe(confirmed => {
      if (confirmed) {
        run();
      }
    });
  }

  private performDayToggle(memberId: number, displayName: string, date: string): void {
    if (this.writeInFlight) {
      return;
    }

    const groupName = this.groupName();
    if (!groupName) {
      return;
    }

    const previous = this.stateSubject.value;
    const existing = previous.entries.find(entry =>
      entry.memberId === memberId && entry.kind === 'DAY' && entry.date === date) ?? null;

    let optimisticEntry: AvailabilityEntry;
    let action: () => Observable<AvailabilityEntry | void>;
    let deleting = false;

    if (!existing) {
      optimisticEntry = {
        id: this.nextTempId--,
        memberId,
        displayName,
        kind: 'DAY',
        status: 'FREE',
        date,
        dayOfWeek: null,
        startTime: null,
        endTime: null,
        endDate: null,
        endDayOfWeek: null,
        timeZone: null
      };
      action = () => this.availabilityService.create(
        groupName, memberId, {kind: 'DAY', status: 'FREE', date});
    } else if (existing.status === 'FREE') {
      optimisticEntry = {...existing, status: 'BUSY'};
      action = () => this.availabilityService.update(
        groupName, memberId, existing.id, {kind: 'DAY', status: 'BUSY', date});
    } else {
      optimisticEntry = existing;
      deleting = true;
      action = () => this.availabilityService.delete(groupName, memberId, existing.id);
    }

    const entries = deleting
      ? previous.entries.filter(entry => entry.id !== optimisticEntry.id)
      : existing
        ? previous.entries.map(entry => entry.id === existing.id ? optimisticEntry : entry)
        : [...previous.entries, optimisticEntry];

    this.stateSubject.next({...previous, entries});
    this.pendingDayWrite = true;
    this.writeInFlight = true;
    this.writeError = null;

    action().pipe(take(1)).subscribe({
      next: (serverEntry) => {
        if (!deleting && serverEntry) {
          const current = this.stateSubject.value;
          const reconciled: AvailabilityEntry = {...optimisticEntry, id: (serverEntry as AvailabilityEntry).id};
          const exists = current.entries.some(entry => entry.id === optimisticEntry.id);
          const nextEntries = exists
            ? current.entries.map(entry => entry.id === optimisticEntry.id ? reconciled : entry)
            : [...current.entries, reconciled];
          this.stateSubject.next({...current, entries: nextEntries});
        }
        this.pendingDayWrite = false;
        this.writeInFlight = false;
        this.reloadIfSkipped();
      },
      error: (error: HttpErrorResponse) => {
        this.stateSubject.next(previous);
        this.pendingDayWrite = false;
        this.writeInFlight = false;
        this.writeError = this.errorMessage(error, 'Could not save that change. Please try again.');
        this.reloadIfSkipped();
      }
    });
  }

  private reloadIfSkipped(): void {
    if (this.reloadSkipped) {
      this.reloadSkipped = false;
      this.reloadRequests$.next(false);
    }
  }

  private runWrite(action: () => Observable<unknown>, onSuccess?: () => void): void {
    if (this.writeInFlight) {
      return;
    }
    this.writeInFlight = true;
    this.writeError = null;
    action().pipe(take(1)).subscribe({
      next: () => {
        onSuccess?.();
        this.writeInFlight = false;
        this.reloadRequests$.next(false);
      },
      error: (error: HttpErrorResponse) => {
        this.writeError = this.errorMessage(error, 'Could not save that change. Please try again.');
        this.writeInFlight = false;
        this.reloadRequests$.next(false);
      }
    });
  }

  private errorMessage(error: HttpErrorResponse, fallback: string): string {
    if (error.status < 500 && typeof error.error === 'string' && error.error.trim().length > 0) {
      return error.error;
    }
    return fallback;
  }

  private groupName(): string | null {
    return this.authService.claims()?.groupName ?? null;
  }
}

function inputValue(event: Event): string {
  return (event.target as HTMLInputElement | HTMLSelectElement).value;
}

function shortTime(value: string): string {
  return formatClockTime(value);
}

function shortWeekdayForDate(value: string | null): string {
  if (!value) {
    return '';
  }
  const parts = value.slice(0, 10).split('-').map(Number);
  if (parts.length !== 3 || parts.some(Number.isNaN)) {
    return value;
  }
  const date = new Date(parts[0], parts[1] - 1, parts[2]);
  return ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'][date.getDay()] ?? value;
}

function localDateKey(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

function buildDateClass(dayEntries: Map<string, AvailabilityEntry>): (date: Date) => string {
  return (date: Date) => {
    if (!date) {
      return '';
    }
    const entry = dayEntries.get(localDateKey(date));
    if (!entry) {
      return '';
    }
    return entry.status === 'BUSY' ? 'availability-busy' : 'availability-free';
  };
}

function resolveSelectedMember(members: AvailabilityMemberOption[],
                               selectedId: number | null,
                               activeMember: ActiveMember | null): AvailabilityMemberOption | null {
  if (selectedId !== null) {
    const selected = members.find(member => member.id === selectedId);
    if (selected) {
      return selected;
    }
  }

  if (activeMember !== null) {
    const active = members.find(member => member.id === activeMember.id);
    if (active) {
      return active;
    }
  }

  return members.length > 0 ? members[0] : null;
}

interface AvailabilityRange {
  minDate: Date;
  maxDate: Date;
}

function availabilityRange(): AvailabilityRange {
  const today = new Date();
  const minDate = new Date(today.getFullYear(), today.getMonth(), 1);
  const maxDate = new Date(today.getFullYear(), today.getMonth(), today.getDate());
  maxDate.setDate(maxDate.getDate() + 90);
  return {minDate, maxDate};
}

function buildView(data: AvailabilityData,
                   selectedId: number | null,
                   activeMember: ActiveMember | null,
                   range: AvailabilityRange): AvailabilityView {
  const selectedMember = resolveSelectedMember(data.members, selectedId, activeMember);
  const selectedEntries = selectedMember
    ? data.entries.filter(entry => entry.memberId === selectedMember.id)
    : [];

  const dayEntries = new Map<string, AvailabilityEntry>();
  for (const entry of selectedEntries) {
    if (entry.kind === 'DAY' && entry.date) {
      dayEntries.set(entry.date, entry);
    }
  }

  return {
    members: data.members,
    groupedMembers: groupByMember(data.entries),
    selectedMember,
    selectedEntries,
    isEditingOther: selectedMember !== null
      && activeMember !== null
      && selectedMember.id !== activeMember.id,
    dateClass: buildDateClass(dayEntries),
    // A new function on every state change makes MatCalendar re-initialise its month view,
    // which is the only time it re-reads dateClass and repaints the day marks.
    dateFilter: () => true,
    weekdays: WEEKDAYS,
    minDate: range.minDate,
    maxDate: range.maxDate,
    loading: data.loading,
    failed: data.failed,
    viewerZone: data.viewerZone
  };
}

function groupByMember(entries: AvailabilityEntry[]): MemberAvailability[] {
  const byMember = new Map<number, MemberAvailability>();

  for (const entry of entries) {
    let member = byMember.get(entry.memberId);
    if (!member) {
      member = {
        memberId: entry.memberId,
        displayName: entry.displayName,
        weekly: [],
        days: [],
        blocks: []
      };
      byMember.set(entry.memberId, member);
    }

    if (entry.kind === 'WEEKLY') {
      member.weekly.push(entry);
    } else if (entry.kind === 'DAY') {
      member.days.push(entry);
    } else if (entry.kind === 'BLOCK') {
      member.blocks.push(entry);
    }
  }

  const members = Array.from(byMember.values());
  members.sort((first, second) => first.displayName.localeCompare(second.displayName));

  for (const member of members) {
    member.weekly.sort((first, second) => (first.dayOfWeek ?? 0) - (second.dayOfWeek ?? 0));
    member.days.sort((first, second) => (first.date ?? '').localeCompare(second.date ?? ''));
    member.blocks.sort((first, second) =>
      `${first.date ?? ''} ${first.startTime ?? ''}`.localeCompare(`${second.date ?? ''} ${second.startTime ?? ''}`));
  }

  return members;
}
