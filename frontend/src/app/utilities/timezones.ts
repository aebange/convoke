const FALLBACK_TIME_ZONES: readonly string[] = [
  'UTC',
  'Africa/Cairo',
  'Africa/Johannesburg',
  'Africa/Nairobi',
  'America/Anchorage',
  'America/Chicago',
  'America/Denver',
  'America/Los_Angeles',
  'America/Mexico_City',
  'America/New_York',
  'America/Phoenix',
  'America/Sao_Paulo',
  'America/Toronto',
  'America/Vancouver',
  'Asia/Bangkok',
  'Asia/Dubai',
  'Asia/Hong_Kong',
  'Asia/Kolkata',
  'Asia/Seoul',
  'Asia/Shanghai',
  'Asia/Singapore',
  'Asia/Tokyo',
  'Australia/Adelaide',
  'Australia/Brisbane',
  'Australia/Melbourne',
  'Australia/Perth',
  'Australia/Sydney',
  'Europe/Amsterdam',
  'Europe/Berlin',
  'Europe/Dublin',
  'Europe/Lisbon',
  'Europe/London',
  'Europe/Madrid',
  'Europe/Paris',
  'Europe/Prague',
  'Europe/Rome',
  'Europe/Stockholm',
  'Europe/Warsaw',
  'Pacific/Auckland',
  'Pacific/Honolulu'
];

function buildTimeZones(): readonly string[] {
  const intl = Intl as unknown as {supportedValuesOf?: (key: string) => string[]};
  let zones: string[];
  try {
    zones = typeof intl.supportedValuesOf === 'function'
      ? intl.supportedValuesOf('timeZone')
      : [...FALLBACK_TIME_ZONES];
  } catch {
    zones = [...FALLBACK_TIME_ZONES];
  }
  const unique = new Set<string>(['UTC', ...zones]);
  return Array.from(unique).sort((left, right) => left.localeCompare(right));
}

export const TIME_ZONES: readonly string[] = buildTimeZones();

export function browserTimeZone(): string {
  try {
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    return typeof zone === 'string' && TIME_ZONES.includes(zone) ? zone : 'UTC';
  } catch {
    return 'UTC';
  }
}

export function isKnownTimeZone(zone: unknown): zone is string {
  return typeof zone === 'string' && TIME_ZONES.includes(zone);
}
