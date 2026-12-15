import {Component, Input} from '@angular/core';
import {AvailabilityDayStatus, AvailabilitySummary} from '../../../models/availability/availability.models';
import {formatEventDate} from '../../../utilities/event-time';
import {
  availabilityCellClass,
  availabilityStatusLabel,
  availabilityStatusLetter
} from '../../../utilities/availability-status';

interface MemberAvailability {
  memberId: number;
  displayName: string;
  status: AvailabilityDayStatus;
}

@Component({
  selector: 'app-date-availability',
  templateUrl: './date-availability.component.html',
  styleUrls: ['./date-availability.component.scss']
})
export class DateAvailabilityComponent {

  @Input()
  public date = '';

  @Input()
  public summary: AvailabilitySummary | null = null;

  public get dateLabel(): string {
    return formatEventDate(this.date);
  }

  public get members(): MemberAvailability[] {
    if (!this.summary) {
      return [];
    }
    return this.summary.members.map(member => {
      const day = member.days.find(candidate => candidate.date === this.date);
      return {
        memberId: member.memberId,
        displayName: member.displayName,
        status: day ? day.status : 'NONE'
      };
    });
  }

  public statusLabel(status: AvailabilityDayStatus): string {
    return availabilityStatusLabel(status);
  }

  public statusLetter(status: AvailabilityDayStatus): string {
    return availabilityStatusLetter(status);
  }

  public cellClass(status: AvailabilityDayStatus): string {
    return availabilityCellClass(status);
  }

  public trackByMember(_index: number, member: MemberAvailability): number {
    return member.memberId;
  }
}
