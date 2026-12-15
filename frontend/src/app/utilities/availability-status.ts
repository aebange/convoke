import {AvailabilityDayStatus} from '../models/availability/availability.models';

export function availabilityStatusLabel(status: AvailabilityDayStatus): string {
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

export function availabilityStatusLetter(status: AvailabilityDayStatus): string {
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

export function availabilityCellClass(status: AvailabilityDayStatus): string {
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
