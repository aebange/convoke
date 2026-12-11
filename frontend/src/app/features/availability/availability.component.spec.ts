import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {Observable, of, throwError} from 'rxjs';
import {AvailabilityComponent} from './availability.component';
import {AvailabilityService} from '../../services/availability.service';
import {AuthService} from '../../services/auth.service';
import {AvailabilityEntry} from '../../models/availability/availability.models';

describe('AvailabilityComponent', () => {
  let fixture: ComponentFixture<AvailabilityComponent>;
  let availabilityService: jasmine.SpyObj<AvailabilityService>;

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

  function configure(
    entries: Observable<AvailabilityEntry[]>,
    claims: {groupName?: string} | null = {groupName: 'MyGroup'},
  ): void {
    availabilityService = jasmine.createSpyObj<AvailabilityService>('AvailabilityService', ['list']);
    availabilityService.list.and.returnValue(entries);

    TestBed.configureTestingModule({
      declarations: [AvailabilityComponent],
      imports: [CommonModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {
          provide: AuthService,
          useValue: {claims: () => claims} as unknown as AuthService
        }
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

  it('renders each member with their day, block and weekly entries', () => {
    configure(of([
      entry({id: 1, memberId: 1, displayName: 'Alice', kind: 'DAY', date: '2026-12-24'}),
      entry({
        id: 2, memberId: 1, displayName: 'Alice', kind: 'BLOCK', date: '2026-12-25',
        startTime: '09:00', endTime: '12:00'
      }),
      entry({id: 3, memberId: 2, displayName: 'Bob', kind: 'WEEKLY', date: null, dayOfWeek: 3}),
      entry({id: 4, memberId: 3, displayName: 'Carol', kind: 'DAY', date: '2026-12-26'})
    ]));

    const members = allByTestId('availability-member');
    expect(members.length).toBe(3);

    const alice = members[0];
    expect(alice.querySelector('[data-testid="availability-member-name"]')?.textContent).toContain('Alice');
    expect(alice.querySelector('[data-testid="availability-day-entry"]')?.textContent).toContain('2026-12-24');
    expect(alice.querySelector('[data-testid="availability-block-entry"]')?.textContent).toContain('09:00');
    expect(alice.querySelector('[data-testid="availability-block-entry"]')?.textContent).toContain('12:00');

    const bob = members[1];
    expect(bob.querySelector('[data-testid="availability-member-name"]')?.textContent).toContain('Bob');
    expect(bob.querySelector('[data-testid="availability-weekly-entry"]')?.textContent).toContain('Wednesday');

    const carol = members[2];
    expect(carol.querySelector('[data-testid="availability-member-name"]')?.textContent).toContain('Carol');
    expect(carol.querySelector('[data-testid="availability-day-entry"]')?.textContent).toContain('2026-12-26');
  });

  it('shows a friendly empty state when nobody has availability', () => {
    configure(of([]));

    expect(byTestId('availability-empty')).not.toBeNull();
  });

  it('shows an error state when loading fails', () => {
    configure(throwError(() => new Error('boom')));

    expect(byTestId('availability-error')).not.toBeNull();
  });

  it('shows an error state when the token has no group name', () => {
    configure(of([]), null);

    expect(byTestId('availability-error')).not.toBeNull();
    expect(availabilityService.list).not.toHaveBeenCalled();
  });

  it('retries a failed load through the async state stream', () => {
    configure(throwError(() => new Error('boom')));
    expect(byTestId('availability-error')).not.toBeNull();

    availabilityService.list.and.returnValue(of([entry()]));
    ((byTestId('availability-error') as HTMLElement).querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(availabilityService.list).toHaveBeenCalledTimes(2);
    expect(allByTestId('availability-member').length).toBe(1);
  });
});
