import {Component} from '@angular/core';
import {BehaviorSubject, combineLatest, forkJoin, Observable, of} from 'rxjs';
import {catchError, map, shareReplay, startWith, switchMap} from 'rxjs/operators';
import {EventsService} from '../../services/events.service';
import {AvailabilityService} from '../../services/availability.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {EventSummary} from '../../models/events/event.models';
import {AvailabilitySummary} from '../../models/availability/availability.models';
import {
  availabilityByDay,
  availabilityForDay,
  buildMonthGrid,
  CalendarDay,
  CalendarEventEntry,
  DayAvailability,
  eventsByDay,
  gridRange
} from '../../utilities/calendar';
import {todayDateValue} from '../../utilities/event-dates';
import {browserTimeZone} from '../../utilities/timezones';

const WEEKDAY_LABELS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const MONTH_LABELS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const FULL_MONTH_LABELS = ['January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December'];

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
  grid: CalendarCellView[];
  loading: boolean;
  failed: boolean;
  viewerZone: string;
  isEmpty: boolean;
}

@Component({
  selector: 'app-calendar',
  templateUrl: './calendar.component.html',
  styleUrls: ['./calendar.component.scss']
})
export class CalendarComponent {

  public readonly state$: Observable<CalendarState>;
  public readonly weekdayLabels = WEEKDAY_LABELS;

  private readonly visibleMonth$ = new BehaviorSubject<CalendarVisibleMonth>(
    visibleMonthFor(new Date()));
  private readonly reloadRequests$ = new BehaviorSubject<void>(undefined);

  public constructor(
    private eventsService: EventsService,
    private availabilityService: AvailabilityService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService
  ) {
    this.state$ = combineLatest([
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
  }

  public previous(): void {
    this.visibleMonth$.next(shiftVisibleMonth(this.visibleMonth$.value, -1));
  }

  public next(): void {
    this.visibleMonth$.next(shiftVisibleMonth(this.visibleMonth$.value, 1));
  }

  public today(): void {
    this.visibleMonth$.next(visibleMonthFor(new Date()));
  }

  public retry(): void {
    this.reloadRequests$.next();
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

  public visibleEvents(cell: CalendarCellView): CalendarEventEntry[] {
    return cell.events.slice(0, 2);
  }

  public moreCount(cell: CalendarCellView): number {
    return Math.max(0, cell.events.length - 2);
  }

  public availabilityLabel(availability: DayAvailability): string {
    const base = `${availability.free} free`;
    return availability.partial > 0 ? `${base} · ${availability.partial} partly` : base;
  }

  public availabilityClass(availability: DayAvailability): string {
    if (availability.total === 0) {
      return 'bg-gray-50 text-gray-400';
    }
    if (availability.free === 0 && availability.partial === 0) {
      return 'bg-gray-100 text-gray-600';
    }
    const ratio = availability.free / availability.total;
    if (ratio >= 0.75) {
      return 'bg-secondary-100 text-secondary-800';
    }
    if (ratio >= 0.5) {
      return 'bg-secondary-50 text-secondary-700';
    }
    return 'bg-amber-50 text-amber-800';
  }

  public cellAriaLabel(cell: CalendarCellView): string {
    const eventCount = cell.events.length;
    const eventPart = eventCount === 0
      ? 'no events'
      : `${eventCount} event${eventCount === 1 ? '' : 's'}`;
    const availabilityPart = cell.availability.total === 0
      ? 'no availability info'
      : this.availabilityLabel(cell.availability);
    return `${this.dateLabel(cell.date)}, ${eventPart}, ${availabilityPart}`;
  }

  public trackByDate(_index: number, cell: CalendarCellView): string {
    return cell.date;
  }

  public trackByEventId(_index: number, event: CalendarEventEntry): number {
    return event.id;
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
      return of(this.buildState(visibleMonth, rawGrid, [], null, viewerZone, false, true));
    }

    const range = gridRange(rawGrid);
    return forkJoin({
      events: this.eventsService.list(groupName),
      summary: this.availabilityService.summary(
        groupName, range.from, range.to, viewerZone)
    }).pipe(
      map(({events, summary}) =>
        this.buildState(visibleMonth, rawGrid, events, summary, viewerZone, false, false)),
      startWith(this.buildState(visibleMonth, rawGrid, [], null, viewerZone, true, false)),
      catchError(() =>
        of(this.buildState(visibleMonth, rawGrid, [], null, viewerZone, false, true)))
    );
  }

  private buildState(
    visibleMonth: CalendarVisibleMonth,
    rawGrid: CalendarDay[],
    events: EventSummary[],
    summary: AvailabilitySummary | null,
    viewerZone: string,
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
