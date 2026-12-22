import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {BehaviorSubject, of, Subject, throwError} from 'rxjs';
import {AvailabilitySummaryComponent} from './availability-summary.component';
import {AvailabilityService} from '../../services/availability.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {ActiveMember} from '../../models/groups/group.models';
import {
  AvailabilityDayStatus,
  AvailabilitySummary,
  SummaryDay,
  SummaryWindow
} from '../../models/availability/availability.models';

describe('AvailabilitySummaryComponent', () => {
  const TODAY = new Date(2026, 2, 10, 12, 0, 0);

  const ALICE_STATUSES: Record<string, AvailabilityDayStatus> = {
    '2026-03-10': 'FREE',
    '2026-03-11': 'BUSY',
    '2026-03-12': 'PARTIAL',
    '2026-03-13': 'NONE'
  };

  let fixture: ComponentFixture<AvailabilitySummaryComponent>;
  let availabilityService: jasmine.SpyObj<AvailabilityService>;
  let activeMemberSubject: BehaviorSubject<ActiveMember | null>;

  const TEST_MEMBER: ActiveMember = {
    id: 1, groupId: 7, displayName: 'Alice', timeZone: 'UTC'
  };

  function sessionStub(zone: string): MemberSessionService {
    const member = {...TEST_MEMBER, timeZone: zone};
    return {
      activeMember$: of(member),
      currentMember: () => member
    } as unknown as MemberSessionService;
  }

  beforeEach(() => {
    jasmine.clock().install();
    jasmine.clock().mockDate(TODAY);
  });

  afterEach(() => {
    jasmine.clock().uninstall();
  });

  function configure(
    claims: {groupName?: string} | null = {groupName: 'MyGroup'},
    memberZone = 'UTC',
    summaryFor?: (from: Date | string, to: Date | string, viewerZone: string) => AvailabilitySummary
  ): void {
    activeMemberSubject = new BehaviorSubject<ActiveMember | null>({
      ...TEST_MEMBER, timeZone: memberZone
    });
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    availabilityService.summary.and.callFake(
      (_groupName: string, from: Date | string, to: Date | string, viewerZone?: string) =>
        of(summaryFor
          ? summaryFor(from, to, viewerZone ?? memberZone)
          : buildSummary(from as Date, to as Date)));

    TestBed.configureTestingModule({
      declarations: [AvailabilitySummaryComponent],
      imports: [CommonModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {
          provide: AuthService,
          useValue: {claims: () => claims} as unknown as AuthService
        },
        {
          provide: MemberSessionService,
          useValue: {
            activeMember$: activeMemberSubject.asObservable(),
            currentMember: () => activeMemberSubject.value
          } as unknown as MemberSessionService
        }
      ]
    });

    fixture = TestBed.createComponent(AvailabilitySummaryComponent);
    fixture.detectChanges();
  }

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  function cells(): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll('[data-testid="summary-cell"]'));
  }

  function cell(memberId: number, date: string): HTMLElement {
    const element = fixture.nativeElement.querySelector(
      `[data-testid="summary-cell"][data-member-id="${memberId}"][data-date="${date}"]`);
    if (!element) {
      throw new Error(`No cell for member ${memberId} on ${date}`);
    }
    return element as HTMLElement;
  }

  function dateHeaders(): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll('[data-testid="summary-date-header"]'));
  }

  function click(testId: string): void {
    const element = byTestId(testId) as HTMLButtonElement;
    element.click();
    fixture.detectChanges();
  }

  function tap(memberId: number, date: string): void {
    cell(memberId, date).dispatchEvent(new MouseEvent('click', {bubbles: true, detail: 1}));
    fixture.detectChanges();
  }

  function lastRequest(): {groupName: string, from: string, to: string} {
    const args = availabilityService.summary.calls.mostRecent().args;
    return {
      groupName: args[0],
      from: isoDate(args[1] as Date),
      to: isoDate(args[2] as Date)
    };
  }

  it('renders one row per member and one column per date', () => {
    configure();

    const rows = fixture.nativeElement.querySelectorAll('[data-testid="summary-member-row"]');
    expect(rows.length).toBe(2);
    expect((rows[0] as HTMLElement).textContent).toContain('Alice');
    expect((rows[1] as HTMLElement).textContent).toContain('Bob');

    const headers = dateHeaders();
    expect(headers.length).toBe(14);
    expect(headers[0].getAttribute('data-date')).toBe('2026-03-10');
    expect(headers[13].getAttribute('data-date')).toBe('2026-03-23');
    expect(headers[0].textContent).toContain('Tue');
    expect(headers[0].textContent).toContain('10');
  });

  it('shows a letter, colour and aria-label for every status', () => {
    configure();

    const free = cell(1, '2026-03-10');
    expect(free.getAttribute('aria-label')).toBe('Alice, Tue 10 Mar: free');
    expect(free.textContent).toContain('F');
    expect(free.classList).toContain('summary-cell-free');

    const busy = cell(1, '2026-03-11');
    expect(busy.getAttribute('aria-label')).toBe('Alice, Wed 11 Mar: busy');
    expect(busy.textContent).toContain('B');
    expect(busy.classList).toContain('summary-cell-busy');

    const partial = cell(1, '2026-03-12');
    expect(partial.getAttribute('aria-label')).toBe('Alice, Thu 12 Mar: partly');
    expect(partial.textContent).toContain('P');
    expect(partial.classList).toContain('summary-cell-partial');

    const none = cell(1, '2026-03-13');
    expect(none.getAttribute('aria-label')).toBe('Alice, Fri 13 Mar: no info');
    expect(none.textContent).toContain('–');
    expect(none.classList).toContain('summary-cell-none');

    expect(cells().length).toBe(28);
  });

  it('choosing a preset requests the new range and updates the header dates', () => {
    configure();
    expect(lastRequest()).toEqual({groupName: 'MyGroup', from: '2026-03-10', to: '2026-03-23'});

    click('summary-preset-week');

    expect(lastRequest()).toEqual({groupName: 'MyGroup', from: '2026-03-10', to: '2026-03-16'});
    const headers = dateHeaders();
    expect(headers.length).toBe(7);
    expect(headers[6].getAttribute('data-date')).toBe('2026-03-16');

    click('summary-preset-month');

    expect(lastRequest()).toEqual({groupName: 'MyGroup', from: '2026-03-10', to: '2026-04-08'});
    expect(dateHeaders().length).toBe(30);
  });

  it('next and previous step by the window length', () => {
    configure();

    click('summary-next');

    expect(lastRequest()).toEqual({groupName: 'MyGroup', from: '2026-03-24', to: '2026-04-06'});
    expect(dateHeaders()[0].getAttribute('data-date')).toBe('2026-03-24');

    click('summary-previous');

    expect(lastRequest()).toEqual({groupName: 'MyGroup', from: '2026-03-10', to: '2026-03-23'});
    expect(dateHeaders()[0].getAttribute('data-date')).toBe('2026-03-10');
  });

  it('the Today button returns to the current window', () => {
    configure();

    click('summary-next');
    expect(dateHeaders()[0].getAttribute('data-date')).toBe('2026-03-24');

    click('summary-today');

    expect(lastRequest()).toEqual({groupName: 'MyGroup', from: '2026-03-10', to: '2026-03-23'});
    expect(dateHeaders()[0].getAttribute('data-date')).toBe('2026-03-10');
  });

  it('shows loading and then the grid', () => {
    const subject = new Subject<AvailabilitySummary>();
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    availabilityService.summary.and.returnValue(subject.asObservable());

    TestBed.configureTestingModule({
      declarations: [AvailabilitySummaryComponent],
      imports: [CommonModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {provide: AuthService, useValue: {claims: () => ({groupName: 'MyGroup'})} as unknown as AuthService},
        {provide: MemberSessionService, useValue: sessionStub('UTC')}
      ]
    });
    fixture = TestBed.createComponent(AvailabilitySummaryComponent);
    fixture.detectChanges();

    expect(byTestId('summary-loading')).not.toBeNull();
    expect(byTestId('summary-grid')).toBeNull();

    subject.next(buildSummary(new Date(2026, 2, 10), new Date(2026, 2, 23)));
    subject.complete();
    fixture.detectChanges();

    expect(byTestId('summary-loading')).toBeNull();
    expect(byTestId('summary-grid')).not.toBeNull();
  });

  it('shows the error state and retries the load', () => {
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    availabilityService.summary.and.returnValue(throwError(() => new Error('boom')));

    TestBed.configureTestingModule({
      declarations: [AvailabilitySummaryComponent],
      imports: [CommonModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {provide: AuthService, useValue: {claims: () => ({groupName: 'MyGroup'})} as unknown as AuthService},
        {provide: MemberSessionService, useValue: sessionStub('UTC')}
      ]
    });
    fixture = TestBed.createComponent(AvailabilitySummaryComponent);
    fixture.detectChanges();

    expect(byTestId('summary-error')).not.toBeNull();
    expect(byTestId('summary-grid')).toBeNull();

    availabilityService.summary.and.returnValue(
      of(buildSummary(new Date(2026, 2, 10), new Date(2026, 2, 23))));
    const retry = (byTestId('summary-error') as HTMLElement).querySelector('button') as HTMLButtonElement;
    retry.click();
    fixture.detectChanges();

    expect(availabilityService.summary).toHaveBeenCalledTimes(2);
    expect(byTestId('summary-error')).toBeNull();
    expect(byTestId('summary-grid')).not.toBeNull();
  });

  it('shows the empty state when the group has no members', () => {
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['summary']);
    availabilityService.summary.and.returnValue(of({
      from: '2026-03-10',
      to: '2026-03-23',
      members: []
    }));

    TestBed.configureTestingModule({
      declarations: [AvailabilitySummaryComponent],
      imports: [CommonModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {provide: AuthService, useValue: {claims: () => ({groupName: 'MyGroup'})} as unknown as AuthService},
        {provide: MemberSessionService, useValue: sessionStub('UTC')}
      ]
    });
    fixture = TestBed.createComponent(AvailabilitySummaryComponent);
    fixture.detectChanges();

    expect(byTestId('summary-empty')).not.toBeNull();
    expect(byTestId('summary-grid')).toBeNull();
  });

  it('shows the error state without a group name and does not call the service', () => {
    configure(null);

    expect(byTestId('summary-error')).not.toBeNull();
    expect(availabilityService.summary).not.toHaveBeenCalled();
  });

  it('renders each cell as a button', () => {
    configure();

    expect(cell(1, '2026-03-10').tagName).toBe('BUTTON');
  });

  it('opens a detail panel with the time windows when a partial cell is tapped', () => {
    configure();

    tap(1, '2026-03-12');

    expect(byTestId('summary-detail')).not.toBeNull();
    expect(byTestId('summary-detail-title')?.textContent).toContain('Alice');
    expect(byTestId('summary-detail-title')?.textContent).toContain('Thu 12 Mar');
    expect(byTestId('summary-detail-status')?.textContent).toContain('Partly');

    const windows = fixture.nativeElement.querySelectorAll('[data-testid="summary-detail-window"]');
    expect(windows.length).toBe(1);
    expect((windows[0] as HTMLElement).textContent).toContain('Busy 9:00 AM–12:00 PM');
    expect(byTestId('summary-detail-no-windows')).toBeNull();
  });

  it('shows the status and no windows for free and busy cells', () => {
    configure();

    tap(1, '2026-03-10');
    expect(byTestId('summary-detail-status')?.textContent).toContain('Free');
    expect(byTestId('summary-detail-no-windows')).not.toBeNull();
    expect(byTestId('summary-detail-windows')).toBeNull();

    tap(1, '2026-03-11');
    expect(byTestId('summary-detail-title')?.textContent).toContain('Wed 11 Mar');
    expect(byTestId('summary-detail-status')?.textContent).toContain('Busy');
    expect(byTestId('summary-detail-no-windows')).not.toBeNull();
  });

  it('closes the detail panel on a second tap, Escape, or the close button', () => {
    configure();

    tap(1, '2026-03-12');
    expect(byTestId('summary-detail')).not.toBeNull();

    tap(1, '2026-03-12');
    expect(byTestId('summary-detail')).toBeNull();

    tap(1, '2026-03-12');
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape'}));
    fixture.detectChanges();
    expect(byTestId('summary-detail')).toBeNull();

    tap(1, '2026-03-12');
    (byTestId('summary-detail-close') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(byTestId('summary-detail')).toBeNull();
  });

  it('opens the detail panel on keyboard activation and keeps it open', () => {
    configure();
    const keyboardActivate = (): MouseEvent => new MouseEvent('click', {bubbles: true, detail: 0});

    cell(1, '2026-03-12').dispatchEvent(keyboardActivate());
    fixture.detectChanges();
    expect(byTestId('summary-detail')).not.toBeNull();

    cell(1, '2026-03-12').dispatchEvent(keyboardActivate());
    fixture.detectChanges();
    expect(byTestId('summary-detail')).not.toBeNull();
  });

  it('closes the detail panel when the range changes', () => {
    configure();
    tap(1, '2026-03-12');
    expect(byTestId('summary-detail')).not.toBeNull();

    click('summary-next');

    expect(byTestId('summary-detail')).toBeNull();
  });

  it('exposes the status and windows in the cell title for hover', () => {
    configure();

    expect(cell(1, '2026-03-10').getAttribute('title')).toBe('Alice, Tue 10 Mar: Free');
    expect(cell(1, '2026-03-12').getAttribute('title'))
      .toBe('Alice, Thu 12 Mar: Partly · Busy 9:00 AM–12:00 PM');
  });

  it('requests the summary with the viewer zone and shows the zone note', () => {
    configure({groupName: 'MyGroup'}, 'Asia/Tokyo');

    expect(availabilityService.summary).toHaveBeenCalledWith(
      'MyGroup', jasmine.any(Date), jasmine.any(Date), 'Asia/Tokyo');
    expect(byTestId('summary-zone-note')?.textContent).toContain('Times shown in Asia/Tokyo');
  });

  it('renders a converted window returned by the service', () => {
    configure({groupName: 'MyGroup'}, 'Asia/Tokyo', summaryWithWindow('14:00:00', '17:00:00'));

    expect(cell(1, '2026-03-12').getAttribute('title')).toContain('Busy 2:00 PM–5:00 PM');

    tap(1, '2026-03-12');

    expect(byTestId('summary-detail-window')?.textContent).toContain('Busy 2:00 PM–5:00 PM');
  });

  it('renders a window ending at midnight as midnight', () => {
    configure({groupName: 'MyGroup'}, 'UTC', summaryWithWindow('23:00:00', '23:59:59'));

    expect(cell(1, '2026-03-12').getAttribute('title')).toContain('midnight');

    tap(1, '2026-03-12');

    expect(byTestId('summary-detail-window')?.textContent).toContain('Busy 11:00 PM–midnight');
  });

  it('keeps the cell and open detail panel consistent when the viewer zone changes', () => {
    configure({groupName: 'MyGroup'}, 'UTC', (from, to, zone) => {
      const summary = buildSummary(from as Date, to as Date);
      const day = summary.members[0].days.find(candidate => candidate.date === '2026-03-12');
      if (day && zone === 'Asia/Tokyo') {
        day.status = 'BUSY';
        day.windows = [{startTime: '14:00:00', endTime: '17:00:00', status: 'BUSY'}];
      }
      return summary;
    });

    tap(1, '2026-03-12');
    expect(cell(1, '2026-03-12').getAttribute('aria-label')).toContain('partly');
    expect(byTestId('summary-detail-window')?.textContent).toContain('Busy 9:00 AM–12:00 PM');

    activeMemberSubject.next({...TEST_MEMBER, timeZone: 'Asia/Tokyo'});
    fixture.detectChanges();

    expect(availabilityService.summary.calls.mostRecent().args[3]).toBe('Asia/Tokyo');
    expect(cell(1, '2026-03-12').getAttribute('aria-label')).toContain('busy');
    expect(byTestId('summary-detail-status')?.textContent).toContain('Busy');
    expect(byTestId('summary-detail-window')?.textContent).toContain('Busy 2:00 PM–5:00 PM');
  });

  function summaryWithWindow(
    startTime: string,
    endTime: string,
    status: 'BUSY' | 'FREE' = 'BUSY'
  ): (from: Date | string, to: Date | string, viewerZone: string) => AvailabilitySummary {
    return (from, to) => {
      const summary = buildSummary(from as Date, to as Date);
      const day = summary.members[0].days.find(candidate => candidate.date === '2026-03-12');
      if (day) {
        day.status = 'PARTIAL';
        day.windows = [{startTime, endTime, status}];
      }
      return summary;
    };
  }

  function buildSummary(from: Date, to: Date): AvailabilitySummary {
    return {
      from: isoDate(from),
      to: isoDate(to),
      members: [
        {memberId: 1, displayName: 'Alice', days: buildDays(from, to, ALICE_STATUSES)},
        {memberId: 2, displayName: 'Bob', days: buildDays(from, to, {})}
      ]
    };
  }
});

function buildDays(from: Date,
                   to: Date,
                   statuses: Record<string, AvailabilityDayStatus>): SummaryDay[] {
  const days: SummaryDay[] = [];
  let cursor = from;

  while (cursor.getTime() <= to.getTime()) {
    const date = isoDate(cursor);
    const windows: SummaryWindow[] = date === '2026-03-12'
      ? [{startTime: '09:00:00', endTime: '12:00:00', status: 'BUSY'}]
      : [];
    days.push({date, status: statuses[date] ?? 'NONE', windows});
    cursor = new Date(cursor.getFullYear(), cursor.getMonth(), cursor.getDate() + 1);
  }

  return days;
}

function isoDate(value: Date): string {
  const year = value.getFullYear();
  const month = String(value.getMonth() + 1).padStart(2, '0');
  const day = String(value.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}
