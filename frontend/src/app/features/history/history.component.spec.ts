import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {Observable, of, Subject, throwError} from 'rxjs';
import {HistoryComponent} from './history.component';
import {GroupHistoryService} from '../../services/group-history.service';
import {AuthService} from '../../services/auth.service';
import {GroupHistoryEntry} from '../../models/history/group-history-entry.model';

describe('HistoryComponent', () => {
  let fixture: ComponentFixture<HistoryComponent>;
  let historyService: jasmine.SpyObj<GroupHistoryService>;

  const entry = (overrides: Partial<GroupHistoryEntry> = {}): GroupHistoryEntry => ({
    id: 1,
    actorName: 'Alice',
    action: 'MEMBER_ADDED',
    details: 'Added Alice',
    createdAt: '2026-01-02T03:04:05',
    ...overrides
  });

  function configure(
    history: Observable<GroupHistoryEntry[]>,
    claims: {groupName?: string} | null = {groupName: 'MyGroup'},
  ): void {
    historyService = jasmine.createSpyObj<GroupHistoryService>('GroupHistoryService', ['getHistory']);
    historyService.getHistory.and.returnValue(history);

    TestBed.configureTestingModule({
      declarations: [HistoryComponent],
      imports: [CommonModule],
      providers: [
        {provide: GroupHistoryService, useValue: historyService},
        {
          provide: AuthService,
          useValue: {claims: () => claims} as unknown as AuthService
        }
      ]
    });

    fixture = TestBed.createComponent(HistoryComponent);
    fixture.detectChanges();
  }

  function renderedEntries(): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll('[data-testid="history-entry"]'));
  }

  function byTestId(testId: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(`[data-testid="${testId}"]`) as HTMLElement | null;
  }

  it('renders actor, readable action, details, timestamp, and newest-first order', () => {
    const newer = entry({id: 2, actorName: 'Bob', action: 'MEMBER_ADDED', details: 'Added Bob'});
    const older = entry({id: 1, actorName: 'Alice', action: 'EVENT_EDITED', details: 'Changed the date'});

    configure(of([newer, older]));

    const rendered = renderedEntries();
    expect(rendered.length).toBe(2);
    expect(rendered[0].textContent).toContain('Bob');
    expect(rendered[0].textContent).toContain('Member added');
    expect(rendered[0].textContent).toContain('Added Bob');
    expect(rendered[1].textContent).toContain('Alice');
    expect(rendered[1].textContent).toContain('Event edited');
    expect(byTestId('history-timestamp')?.getAttribute('datetime')).toBe(newer.createdAt);
    expect(byTestId('history-timestamp')?.textContent).toContain('2026');
  });

  it('renders details as escaped text rather than HTML', () => {
    configure(of([entry({details: '<script>alert("x")</script>'})]));

    expect(byTestId('history-details')?.textContent).toContain('<script>alert("x")</script>');
    expect(fixture.nativeElement.querySelector('script')).toBeNull();
  });

  it('shows loading and then the empty state', () => {
    const subject = new Subject<GroupHistoryEntry[]>();
    configure(subject.asObservable());

    expect(byTestId('history-loading')).not.toBeNull();

    subject.next([]);
    subject.complete();
    fixture.detectChanges();

    expect(byTestId('history-loading')).toBeNull();
    expect(byTestId('history-empty')).not.toBeNull();
  });

  it('shows the error state when loading fails', () => {
    configure(throwError(() => new Error('boom')));

    expect(byTestId('history-error')).not.toBeNull();
  });

  it('shows the error state when the token has no group name', () => {
    configure(of([]), null);

    expect(byTestId('history-error')).not.toBeNull();
    expect(historyService.getHistory).not.toHaveBeenCalled();
  });

  it('retries a failed load through the async state stream', () => {
    configure(throwError(() => new Error('boom')));
    expect(byTestId('history-error')).not.toBeNull();

    historyService.getHistory.and.returnValue(of([entry()]));
    ((byTestId('history-error') as HTMLElement).querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(historyService.getHistory).toHaveBeenCalledTimes(2);
    expect(renderedEntries().length).toBe(1);
  });

  it('shows friendly labels for date-added and vote-cast actions', () => {
    configure(of([
      entry({id: 2, action: 'EVENT_VOTE_CAST', details: 'Yes'}),
      entry({id: 1, action: 'EVENT_DATE_ADDED', details: '2026-12-20'})
    ]));

    const actionElements: HTMLElement[] = Array.from(
      fixture.nativeElement.querySelectorAll('[data-testid="history-action"]') as NodeListOf<HTMLElement>
    );
    const actions = actionElements.map(element => element.textContent?.trim());
    expect(actions).toEqual(['Vote cast', 'Date added']);
    expect(renderedEntries()[0].textContent).toContain('Yes');
    expect(renderedEntries()[1].textContent).toContain('2026-12-20');
  });

  it('renders Event updated and votes reset entries with the editor name', () => {
    configure(of([
      entry({id: 6, actorName: 'Bob', action: 'EVENT_VOTES_RESET', details: '3 votes'}),
      entry({
        id: 5,
        actorName: 'Bob',
        action: 'EVENT_UPDATED',
        details: 'title "Games night" -> "Games night 2"'
      })
    ]));

    const actionElements: HTMLElement[] = Array.from(
      fixture.nativeElement.querySelectorAll('[data-testid="history-action"]') as NodeListOf<HTMLElement>
    );
    expect(actionElements.map(element => element.textContent?.trim()))
      .toEqual(['Event votes reset', 'Event updated']);
    const rendered = renderedEntries();
    expect(rendered[0].textContent).toContain('Bob');
    expect(rendered[0].textContent).toContain('3 votes');
    expect(rendered[1].textContent).toContain('Bob');
    expect(rendered[1].textContent).toContain('Games night');
  });

  it('renders a cancelled event entry with the actor name', () => {
    configure(of([
      entry({
        id: 4,
        actorName: 'Bob',
        action: 'EVENT_CANCELLED',
        details: 'Games night'
      })
    ]));

    const rendered = renderedEntries();
    expect(rendered.length).toBe(1);
    expect(byTestId('history-actor')?.textContent).toContain('Bob');
    expect(byTestId('history-action')?.textContent?.trim()).toBe('Event cancelled');
    expect(byTestId('history-details')?.textContent).toContain('Games night');
  });

  it('shows a friendly label and details for an RSVP history entry', () => {
    configure(of([
      entry({
        id: 3,
        actorName: 'Bob',
        action: 'EVENT_RSVP_SET',
        details: 'Games night: GOING, 2 guests'
      })
    ]));

    const rendered = renderedEntries();
    expect(rendered.length).toBe(1);
    expect(byTestId('history-actor')?.textContent).toContain('Bob');
    expect(byTestId('history-action')?.textContent?.trim()).toBe('RSVP set');
    expect(byTestId('history-details')?.textContent).toContain('Games night: GOING, 2 guests');
  });
});
