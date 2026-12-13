import {Component, HostListener, Input} from '@angular/core';
import {BehaviorSubject, Observable, of} from 'rxjs';
import {catchError, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../services/auth.service';
import {AvailabilityService} from '../../services/availability.service';
import {
  AvailabilityDayStatus,
  AvailabilitySummary,
  SummaryDay,
  SummaryMember,
  SummaryWindow
} from '../../models/availability/availability.models';

export type SummaryPreset = 'week' | 'two-weeks' | 'month';

interface SummaryViewWindow {
  preset: SummaryPreset;
  start: Date;
}

interface SummaryState {
  window: SummaryViewWindow;
  summary: AvailabilitySummary | null;
  loading: boolean;
  failed: boolean;
}

interface SelectedCell {
  member: SummaryMember;
  day: SummaryDay;
}

const PRESET_DAYS: Record<SummaryPreset, number> = {
  'week': 7,
  'two-weeks': 14,
  'month': 30
};

const WEEKDAY_LABELS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const MONTH_LABELS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

@Component({
  selector: 'app-availability-summary',
  templateUrl: './availability-summary.component.html',
  styleUrls: ['./availability-summary.component.scss']
})
export class AvailabilitySummaryComponent {

  public readonly state$: Observable<SummaryState>;
  public readonly detail$: Observable<SelectedCell | null>;
  private readonly window$ = new BehaviorSubject<SummaryViewWindow>({
    preset: 'two-weeks',
    start: startOfToday()
  });
  private readonly selected$ = new BehaviorSubject<SelectedCell | null>(null);

  public constructor(
    private availabilityService: AvailabilityService,
    private authService: AuthService,
  ) {
    this.state$ = this.window$.pipe(
      switchMap(window => this.requestSummary(window))
    );
    this.detail$ = this.selected$.asObservable();
  }

  @Input()
  public set initialPreset(preset: SummaryPreset) {
    const current = this.window$.value;
    if (preset && preset !== current.preset) {
      this.window$.next({preset, start: current.start});
    }
  }

  public selectPreset(preset: SummaryPreset, state: SummaryState): void {
    this.closeDetail();
    this.window$.next({preset, start: state.window.start});
  }

  public previous(state: SummaryState): void {
    this.shift(state, -1);
  }

  public next(state: SummaryState): void {
    this.shift(state, 1);
  }

  public today(state: SummaryState): void {
    this.closeDetail();
    this.window$.next({preset: state.window.preset, start: startOfToday()});
  }

  public retry(state: SummaryState): void {
    this.closeDetail();
    this.window$.next({preset: state.window.preset, start: state.window.start});
  }

  public presetLabel(preset: SummaryPreset): string {
    switch (preset) {
      case 'week':
        return '1 week';
      case 'month':
        return '1 month';
      default:
        return '2 weeks';
    }
  }

  public rangeLabel(window: SummaryViewWindow): string {
    const end = addDays(window.start, daysInPreset(window.preset) - 1);
    return `${formatDate(window.start)} – ${formatDate(end)}`;
  }

  public firstDays(summary: AvailabilitySummary): SummaryDay[] {
    return summary.members.length > 0 ? summary.members[0].days : [];
  }

  public weekdayLabel(date: string): string {
    return WEEKDAY_LABELS[parseLocalDate(date).getDay()];
  }

  public dayOfMonth(date: string): number {
    return parseLocalDate(date).getDate();
  }

  public isToday(date: string): boolean {
    return sameDay(parseLocalDate(date), startOfToday());
  }

  public statusLabel(status: AvailabilityDayStatus): string {
    switch (status) {
      case 'FREE':
        return 'free';
      case 'BUSY':
        return 'busy';
      case 'PARTIAL':
        return 'partly';
      default:
        return 'no info';
    }
  }

  public statusLetter(status: AvailabilityDayStatus): string {
    switch (status) {
      case 'FREE':
        return 'F';
      case 'BUSY':
        return 'B';
      case 'PARTIAL':
        return 'P';
      default:
        return '–';
    }
  }

  public cellClass(status: AvailabilityDayStatus): string {
    switch (status) {
      case 'FREE':
        return 'summary-cell-free';
      case 'BUSY':
        return 'summary-cell-busy';
      case 'PARTIAL':
        return 'summary-cell-partial';
      default:
        return 'summary-cell-none';
    }
  }

  public cellLabel(member: SummaryMember, day: SummaryDay): string {
    const date = parseLocalDate(day.date);
    return `${member.displayName}, ${WEEKDAY_LABELS[date.getDay()]} ${date.getDate()} `
      + `${MONTH_LABELS[date.getMonth()]}: ${this.statusLabel(day.status)}`;
  }

  public trackByMember(_index: number, member: SummaryMember): number {
    return member.memberId;
  }

  public trackByDate(_index: number, day: SummaryDay): string {
    return day.date;
  }

  public trackByWindow(index: number, window: SummaryWindow): string {
    return `${index}-${window.startTime}-${window.endTime}-${window.status}`;
  }

  public onCellClick(member: SummaryMember, day: SummaryDay, event: MouseEvent): void {
    if (event.detail === 0) {
      this.openDetail(member, day);
      return;
    }
    this.toggleDetail(member, day);
  }

  public onCellFocus(member: SummaryMember, day: SummaryDay, event: FocusEvent): void {
    const target = event.target as HTMLElement | null;
    if (target && target.matches(':focus-visible')) {
      this.openDetail(member, day);
    }
  }

  public isSelected(member: SummaryMember, day: SummaryDay): boolean {
    const selected = this.selected$.value;
    return selected !== null
      && selected.member.memberId === member.memberId
      && selected.day.date === day.date;
  }

  public statusTitle(status: AvailabilityDayStatus): string {
    switch (status) {
      case 'FREE':
        return 'Free';
      case 'BUSY':
        return 'Busy';
      case 'PARTIAL':
        return 'Partly';
      default:
        return 'No info';
    }
  }

  public detailDate(date: string): string {
    const parsed = parseLocalDate(date);
    return `${WEEKDAY_LABELS[parsed.getDay()]} ${parsed.getDate()} ${MONTH_LABELS[parsed.getMonth()]}`;
  }

  public windowLabel(window: SummaryWindow): string {
    return `${this.statusTitle(window.status)} ${this.windowTime(window)}`;
  }

  public windowTime(window: SummaryWindow): string {
    return `${shortTime(window.startTime)}–${shortTime(window.endTime)}`;
  }

  public cellTitle(member: SummaryMember, day: SummaryDay): string {
    const base = `${member.displayName}, ${this.detailDate(day.date)}: ${this.statusTitle(day.status)}`;
    if (day.windows.length === 0) {
      return base;
    }
    return `${base} · ${day.windows.map(window => this.windowLabel(window)).join(', ')}`;
  }

  @HostListener('document:keydown.escape')
  public closeDetail(): void {
    this.selected$.next(null);
  }

  public openDetail(member: SummaryMember, day: SummaryDay): void {
    this.selected$.next({member, day});
  }

  private toggleDetail(member: SummaryMember, day: SummaryDay): void {
    if (this.isSelected(member, day)) {
      this.closeDetail();
      return;
    }
    this.openDetail(member, day);
  }

  private shift(state: SummaryState, direction: number): void {
    this.closeDetail();
    const days = daysInPreset(state.window.preset);
    this.window$.next({
      preset: state.window.preset,
      start: addDays(state.window.start, direction * days)
    });
  }

  private requestSummary(window: SummaryViewWindow): Observable<SummaryState> {
    const groupName = this.authService.claims()?.groupName;

    if (!groupName) {
      return of({window, summary: null, loading: false, failed: true});
    }

    const to = addDays(window.start, daysInPreset(window.preset) - 1);

    return this.availabilityService.summary(groupName, window.start, to).pipe(
      map((summary: AvailabilitySummary) => ({window, summary, loading: false, failed: false})),
      startWith({window, summary: null, loading: true, failed: false}),
      catchError(() => of({window, summary: null, loading: false, failed: true}))
    );
  }
}

function daysInPreset(preset: SummaryPreset): number {
  return PRESET_DAYS[preset];
}

function startOfToday(): Date {
  const now = new Date();
  return new Date(now.getFullYear(), now.getMonth(), now.getDate());
}

function addDays(date: Date, days: number): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate() + days);
}

function parseLocalDate(value: string): Date {
  const parts = value.split('-').map(Number);
  return new Date(parts[0], parts[1] - 1, parts[2]);
}

function sameDay(left: Date, right: Date): boolean {
  return left.getFullYear() === right.getFullYear()
    && left.getMonth() === right.getMonth()
    && left.getDate() === right.getDate();
}

function formatDate(date: Date): string {
  return `${date.getDate()} ${MONTH_LABELS[date.getMonth()]} ${date.getFullYear()}`;
}

function shortTime(value: string | null): string {
  return value ? value.slice(0, 5) : '—';
}
