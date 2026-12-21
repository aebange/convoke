export const MAX_CANDIDATE_DATES = 20;
export const MAX_DATE_DAYS_AHEAD = 365;

export type CandidateDateError = 'invalid' | 'inPast' | 'tooFar';

function localDateValue(date: Date): string {
  const pad = (value: number): string => String(value).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

function isRealDate(value: string): boolean {
  const parts = value.split('-').map(Number);
  const date = new Date(Date.UTC(parts[0], parts[1] - 1, parts[2]));
  return date.getUTCFullYear() === parts[0]
    && date.getUTCMonth() === parts[1] - 1
    && date.getUTCDate() === parts[2];
}

export function todayDateValue(now: Date = new Date()): string {
  return localDateValue(now);
}

export function maxDateValue(now: Date = new Date()): string {
  const max = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  max.setDate(max.getDate() + MAX_DATE_DAYS_AHEAD);
  return localDateValue(max);
}

export function candidateDateError(value: string, now: Date = new Date()): CandidateDateError | null {
  const trimmed = value.trim();
  if (trimmed.length === 0) {
    return null;
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(trimmed) || !isRealDate(trimmed)) {
    return 'invalid';
  }
  if (trimmed < todayDateValue(now)) {
    return 'inPast';
  }
  if (trimmed > maxDateValue(now)) {
    return 'tooFar';
  }
  return null;
}

export function candidateDateErrorMessage(value: string, now: Date = new Date()): string | null {
  switch (candidateDateError(value, now)) {
    case 'invalid':
      return 'Enter a valid date.';
    case 'inPast':
      return 'Candidate dates must be today or later.';
    case 'tooFar':
      return `Candidate dates must be within ${MAX_DATE_DAYS_AHEAD} days.`;
    default:
      return null;
  }
}
