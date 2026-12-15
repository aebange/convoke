import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {DateAvailabilityComponent} from './date-availability.component';
import {AvailabilitySummary} from '../../../models/availability/availability.models';

describe('DateAvailabilityComponent', () => {
  let fixture: ComponentFixture<DateAvailabilityComponent>;

  const summary: AvailabilitySummary = {
    from: '2026-12-20',
    to: '2026-12-20',
    members: [
      {
        memberId: 1,
        displayName: 'Alice',
        days: [{date: '2026-12-20', status: 'FREE', windows: []}]
      },
      {
        memberId: 2,
        displayName: 'Bob',
        days: [{date: '2026-12-20', status: 'BUSY', windows: []}]
      },
      {
        memberId: 3,
        displayName: 'Cara',
        days: [{date: '2026-12-20', status: 'PARTIAL', windows: []}]
      },
      {
        memberId: 4,
        displayName: 'Dan',
        days: [{date: '2026-12-21', status: 'FREE', windows: []}]
      }
    ]
  };

  function configure(date: string, availability: AvailabilitySummary | null): void {
    TestBed.configureTestingModule({
      declarations: [DateAvailabilityComponent],
      imports: [CommonModule]
    });
    fixture = TestBed.createComponent(DateAvailabilityComponent);
    fixture.componentInstance.date = date;
    fixture.componentInstance.summary = availability;
    fixture.detectChanges();
  }

  function members(): HTMLElement[] {
    return Array.from(
      fixture.nativeElement.querySelectorAll('[data-testid="date-availability-member"]')
    ) as HTMLElement[];
  }

  it('shows each member status for the date', () => {
    configure('2026-12-20', summary);

    const dateLabel = fixture.nativeElement.querySelector('[data-testid="date-availability-date"]');
    expect(dateLabel.textContent).toContain('20');
    expect(dateLabel.textContent).toContain('Dec');
    expect(dateLabel.textContent).toContain('2026');

    const rows = members();
    expect(rows.length).toBe(4);
    expect(rows[0].textContent).toContain('Alice');
    expect(rows[0].textContent).toContain('free');
    expect(rows[1].textContent).toContain('Bob');
    expect(rows[1].textContent).toContain('busy');
    expect(rows[2].textContent).toContain('Cara');
    expect(rows[2].textContent).toContain('partly');
    expect(rows[3].textContent).toContain('Dan');
    expect(rows[3].textContent).toContain('no info');
  });

  it('shows the status letters for each member status', () => {
    configure('2026-12-20', summary);

    const letters = Array.from(
      fixture.nativeElement.querySelectorAll('[data-testid="date-availability-letter"]')
    ).map(element => (element as HTMLElement).textContent?.trim());

    expect(letters).toEqual(['F', 'B', 'P', '–']);
  });

  it('renders the date with no members when no summary is available', () => {
    configure('2026-12-20', null);

    expect(fixture.nativeElement.querySelector('[data-testid="date-availability-date"]').textContent)
      .toContain('Dec');
    expect(members().length).toBe(0);
  });
});
