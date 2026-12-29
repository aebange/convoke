import {Component, HostListener} from '@angular/core';
import {BehaviorSubject, combineLatest, forkJoin, Observable, of} from 'rxjs';
import {catchError, map, shareReplay, startWith, switchMap} from 'rxjs/operators';
import {EventsService} from '../../services/events.service';
import {AvailabilityService} from '../../services/availability.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {EventSummary} from '../../models/events/event.models';
import {
  AvailabilityDayStatus,
  AvailabilitySummary,
  SummaryWindow
} from '../../models/availability/availability.models';
import {
  availabilityByDay,
  availabilityForDay,
  buildMonthGrid,
  CalendarDay,
  CalendarEventEntry,
  DayAvailability,
  DayAvailabilityMember,
  eventsByDay,
  gridRange
} from '../../utilities/calendar';
import {todayDateValue} from '../../utilities/event-dates';
import {formatClockTime} from '../../utilities/event-time';
import {browserTimeZone} from '../../utilities/timezones';

const WEEKDAY_LABELS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const WEEKDAY_HEADERS: ReadonlyArray<{short: string, full: string}> = [
  {short: 'Su', full: 'Sun'},
  {short: 'Mo', full: 'Mon'},
  {short: 'Tu', full: 'Tue'},
  {short: 'We', full: 'Wed'},
  {short: 'Th', full: 'Thu'},
  {short: 'Fr', full: 'Fri'},
  {short: 'Sa', full: 'Sat'}
];
const MONTH_LABELS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const FULL_MONTH_LABELS = ['January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December'];

const AVAILABILITY_GROUPS: Array<{status: AvailabilityDayStatus, label: string}> = [
  {status: 'FREE', label: 'Free'},
  {status: 'PARTIAL', label: 'Partial'},
  {status: 'BUSY', label: 'Busy'},
  {status: 'NONE', label: 'No data'}
];

export interface CalendarVisibleMonth {
  year: number;
  month: number;
}

export interface CalendarCellView extends CalendarDay {
  events: CalendarEventEntry[];
  availability: DayAvailability;
}

export interface CalendarState {
  visibleMonth: CalendarVisibleMonth;
  groupId: number | null;
  grid: CalendarCellView[];
  loading: boolean;
  failed: boolean;
  viewerZone: string;
  isEmpty: boolean;
}

export interface CalendarDetail {
  date: string;
  events: CalendarEventEntry[];
  availability: DayAvailability;
}

export interface CalendarAvailabilityGroup {
  status: AvailabilityDayStatus;
  label: string;
  members: DayAvailabilityMember[];
}

export type CalendarDotKind = 'confirmed' | 'tentative' | 'more';

export interface CalendarDot {
  kind: CalendarDotKind;
}

export type AvailabilityLevel = 'high' | 'medium' | 'low' | 'none';

@Component({
  selector: 'app-calendar',
  templateUrl: './calendar.component.html',
  styleUrls: ['./calendar.component.scss']
})
export class CalendarComponent {

  public readonly state$: Observable<CalendarState>;
  public readonly detail$: Observable<CalendarDetail | null>;
  public readonly weekdayHeaders = WEEKDAY_HEADERS;

  private readonly visibleMonth$ = new BehaviorSubject<CalendarVisibleMonth>(
    visibleMonthFor(new Date()));
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);
  private readonly selectedDate$ = new BehaviorSubject<string | null>(null);

  public constructor(
    private eventsService: EventsService,
    private availabilityService: AvailabilityService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService
  ) {
    const stateSource$ = combineLatest([
      this.visibleMonth$,
      this.reloadRequests$,
      this.memberSessionService.activeMember$
    ]).pipe(
      map(([visibleMonth, _reload, member]) => ({
        visibleMonth,
        viewerZone: member?.timeZone ?? browserTimeZone()
      })),
      switchMap(({visibleMonth, viewerZone}) =>
        this.requestCalendar(visibleMonth, viewerZone)),
      shareReplay({bufferSize: 1, refCount: true})
    );
    this.state$ = stateSource$;
    this.detail$ = combineLatest([stateSource$, this.selectedDate$]).pipe(
      map(([state, date]) => this.findDetail(state, date))
    );
  }

  public previous(): void {
    this.setVisibleMonth(shiftVisibleMonth(this.visibleMonth$.value, -1));
  }

  public next(): void {
    this.setVisibleMonth(shiftVisibleMonth(this.visibleMonth$.value, 1));
  }

  public today(): void {
    this.setVisibleMonth(visibleMonthFor(new Date()));
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public selectDay(date: string): void {
    if (this.selectedDate$.value === date) {
      this.selectedDate$.next(null);
      return;
    }
    this.selectedDate$.next(date);
  }

  @HostListener('document:keydown.escape')
  public closeDetail(): void {
    this.selectedDate$.next(null);
  }

  public isSelected(date: string): boolean {
    return this.selectedDate$.value === date;
  }

  public monthLabel(month: CalendarVisibleMonth): string {
    return `${FULL_MONTH_LABELS[month.month - 1]} ${month.year}`;
  }

  public dateLabel(date: string): string {
    const parts = date.split('-').map(Number);
    if (parts.length !== 3 || parts.some(Number.isNaN)) {
      return date;
    }
    return `${MONTH_LABELS[parts[1] - 1]} ${parts[2]}`;
  }

  public detailDateLabel(date: string): string {
    const parts = date.split('-').map(Number);
    if (parts.length !== 3 || parts.some(Number.isNaN)) {
      return date;
    }
    const weekday = WEEKDAY_LABELS[
      new Date(Date.UTC(parts[0], parts[1] - 1, parts[2])).getUTCDay()
    ];
    return `${weekday} ${parts[2]} ${MONTH_LABELS[parts[1] - 1]} ${parts[0]}`;
  }

  public visibleEvents(cell: CalendarCellView): CalendarEventEntry[] {
    return cell.events.slice(0, 2);
  }

  public moreCount(cell: CalendarCellView): number {
    return Math.max(0, cell.events.length - 2);
  }

  public eventDots(cell: CalendarCellView): CalendarDot[] {
    const count = cell.events.length;
    if (count === 0) {
      return [];
    }
    const eventDotCount = count > 3 ? 2 : Math.min(count, 3);
    const dots: CalendarDot[] = [];
    for (let index = 0; index < eventDotCount; index++) {
      dots.push({kind: cell.events[index].tentative ? 'tentative' : 'confirmed'});
    }
    if (count > 3) {
      dots.push({kind: 'more'});
    }
    return dots;
  }

  public availabilityLevel(cell: CalendarCellView): AvailabilityLevel {
    return this.levelFor(cell.availability);
  }

  public availabilityBarClass(cell: CalendarCellView): string {
    switch (this.availabilityLevel(cell)) {
      case 'high':
        return 'bg-secondary-500';
      case 'medium':
        return 'bg-secondary-300';
      case 'low':
        return 'bg-amber-400';
      default:
        return 'bg-gray-300';
    }
  }

  public availabilityClass(availability: DayAvailability): string {
    switch (this.levelFor(availability)) {
      case 'high':
        return 'bg-secondary-100 text-secondary-800';
      case 'medium':
        return 'bg-secondary-50 text-secondary-700';
      case 'low':
        return 'bg-amber-50 text-amber-800';
      default:
        return 'bg-gray-50 text-gray-500';
    }
  }

  public availabilityGroups(detail: CalendarDetail): CalendarAvailabilityGroup[] {
    return AVAILABILITY_GROUPS
      .map(group => ({
        status: group.status,
        label: group.label,
        members: detail.availability.members.filter(member => member.status === group.status)
      }))
      .filter(group => group.members.length > 0);
  }

  public windowLabel(window: SummaryWindow): string {
    const label = window.status === 'BUSY' ? 'Busy' : 'Free';
    const start = window.startTime ? formatClockTime(window.startTime) : '—';
    const end = window.endTime ? formatClockTime(window.endTime) : '—';
    return `${label} ${start}–${end}`;
  }

  public cellAriaLabel(cell: CalendarCellView): string {
    const eventCount = cell.events.length;
    const eventPart = eventCount === 0
      ? 'no events'
      : `${eventCount} event${eventCount === 1 ? '' : 's'}`;
    const availabilityPart = cell.availability.total === 0
      ? 'no availability info'
      : `${cell.availability.free} of ${cell.availability.total} free`;
    const parts = [this.dateLabel(cell.date), eventPart, availabilityPart];
    if (cell.isToday) {
      parts.push('today');
    }
    return parts.join(', ');
  }

  public trackByDot(index: number, dot: CalendarDot): string {
    return `${index}-${dot.kind}`;
  }

  public trackByDate(_index: number, cell: CalendarCellView): string {
    return cell.date;
  }

  public trackByEventId(_index: number, event: CalendarEventEntry): number {
    return event.id;
  }

  public trackByGroupStatus(_index: number, group: CalendarAvailabilityGroup): string {
    return group.status;
  }

  public trackByMember(index: number, member: DayAvailabilityMember): string {
    return `${index}-${member.displayName}`;
  }

  public trackByWindow(index: number, window: SummaryWindow): string {
    return `${index}-${window.startTime}-${window.endTime}-${window.status}`;
  }

  private levelFor(availability: DayAvailability): AvailabilityLevel {
    if (availability.total === 0) {
      return 'none';
    }
    if (availability.free === 0 && availability.partial === 0 && availability.busy === 0) {
      return 'none';
    }
    const ratio = availability.free / availability.total;
    if (ratio >= 0.75) {
      return 'high';
    }
    if (ratio >= 0.5) {
      return 'medium';
    }
    return 'low';
  }

  private setVisibleMonth(month: CalendarVisibleMonth): void {
    const selected = this.selectedDate$.value;
    if (selected !== null) {
      const range = gridRange(buildMonthGrid(month.year, month.month, todayDateValue()));
      if (selected < range.from || selected > range.to) {
        this.selectedDate$.next(null);
      }
    }
    this.visibleMonth$.next(month);
  }

  private findDetail(state: CalendarState, date: string | null): CalendarDetail | null {
    if (date === null || state.loading || state.failed) {
      return null;
    }
    const cell = state.grid.find(candidate => candidate.date === date);
    if (!cell) {
      return null;
    }
    return {
      date: cell.date,
      events: cell.events,
      availability: cell.availability
    };
  }

  private requestCalendar(
    visibleMonth: CalendarVisibleMonth,
    viewerZone: string
  ): Observable<CalendarState> {
    const claims = this.authService.claims();
    const groupName = claims?.groupName;
    const groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;
    const rawGrid = buildMonthGrid(visibleMonth.year, visibleMonth.month, todayDateValue());

    if (!groupName || groupId === null) {
      return of(this.buildState(
        visibleMonth, rawGrid, [], null, viewerZone, groupId, false, true));
    }

    const range = gridRange(rawGrid);
    return forkJoin({
      events: this.eventsService.list(groupName),
      summary: this.availabilityService.summary(
        groupName, range.from, range.to, viewerZone)
    }).pipe(
      map(({events, summary}) =>
        this.buildState(visibleMonth, rawGrid, events, summary, viewerZone, groupId, false, false)),
      startWith(this.buildState(
        visibleMonth, rawGrid, [], null, viewerZone, groupId, true, false)),
      catchError(() =>
        of(this.buildState(visibleMonth, rawGrid, [], null, viewerZone, groupId, false, true)))
    );
  }

  private buildState(
    visibleMonth: CalendarVisibleMonth,
    rawGrid: CalendarDay[],
    events: EventSummary[],
    summary: AvailabilitySummary | null,
    viewerZone: string,
    groupId: number | null,
    loading: boolean,
    failed: boolean
  ): CalendarState {
    const eventsMap = eventsByDay(events, viewerZone);
    const availabilityMap = summary ? availabilityByDay(summary) : {};
    const grid: CalendarCellView[] = rawGrid.map(day => ({
      ...day,
      events: eventsMap[day.date] ?? [],
      availability: availabilityForDay(availabilityMap, day.date)
    }));
    return {
      visibleMonth,
      groupId,
      grid,
      loading,
      failed,
      viewerZone,
      isEmpty: !loading && !failed
        && events.length === 0
        && (!summary || summary.members.length === 0)
    };
  }
}

function visibleMonthFor(now: Date): CalendarVisibleMonth {
  return {year: now.getFullYear(), month: now.getMonth() + 1};
}

function shiftVisibleMonth(current: CalendarVisibleMonth, delta: number): CalendarVisibleMonth {
  const total = current.year * 12 + (current.month - 1) + delta;
  const year = Math.floor(total / 12);
  const monthIndex = ((total % 12) + 12) % 12;
  return {year, month: monthIndex + 1};
}
