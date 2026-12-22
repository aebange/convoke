import {
  convertEventTime,
  cutoffDateTimeFor,
  dateValueInZone,
  formatClockTime,
  formatEventDate,
  formatEventDateAndTime,
  formatEventTime,
  formatVotingCutoff,
  formatVotingCutoffAbsolute,
  timeValueInZone
} from './event-time';

describe('formatVotingCutoff', () => {
  const now = new Date('2026-12-21T12:00:00Z');

  function at(offsetMs: number): string {
    return new Date(now.getTime() + offsetMs).toISOString();
  }

  it('formats future cutoffs in relative time', () => {
    expect(formatVotingCutoff(at(2 * 60 * 60 * 1000), now)).toBe('Voting closes in 2 hours');
    expect(formatVotingCutoff(at(4 * 24 * 60 * 60 * 1000), now)).toBe('Voting closes in 4 days');
    expect(formatVotingCutoff(at(60 * 1000), now)).toBe('Voting closes in 1 minute');
    expect(formatVotingCutoff(at(30 * 1000), now)).toBe('Voting closes in less than a minute');
  });

  it('formats past cutoffs as voting closed', () => {
    expect(formatVotingCutoff(at(-10 * 60 * 1000), now)).toBe('Voting closed 10 minutes ago');
    expect(formatVotingCutoff(at(-2 * 60 * 60 * 1000), now)).toBe('Voting closed 2 hours ago');
    expect(formatVotingCutoff(at(-24 * 60 * 60 * 1000), now)).toBe('Voting closed 1 day ago');
    expect(formatVotingCutoff(at(-4 * 24 * 60 * 60 * 1000), now)).toBe('Voting closed 4 days ago');
    expect(formatVotingCutoff(at(-30 * 1000), now)).toBe('Voting closed just now');
    expect(formatVotingCutoff(at(0), now)).toBe('Voting closed just now');
  });

  it('uses the earlier confirmation time once an event is confirmed', () => {
    const futureCutoff = at(4 * 24 * 60 * 60 * 1000);
    const confirmedEarly = at(-10 * 60 * 1000);
    expect(formatVotingCutoff(futureCutoff, now, confirmedEarly))
      .toBe('Voting closed 10 minutes ago');

    const pastCutoff = at(-2 * 60 * 60 * 1000);
    const confirmedLater = at(-5 * 60 * 1000);
    expect(formatVotingCutoff(pastCutoff, now, confirmedLater))
      .toBe('Voting closed 2 hours ago');
  });

  it('keeps an unparseable cutoff readable', () => {
    expect(formatVotingCutoff('not-a-date', now)).toBe('Voting closes not-a-date');
  });
});


describe('event time conversion', () => {
  it('converts between zones', () => {
    expect(convertEventTime('2026-01-15', '19:30', 'Europe/London', 'America/New_York'))
      .toEqual({date: '2026-01-15', time: '14:30'});
  });

  it('rolls the date over when conversion crosses midnight', () => {
    expect(convertEventTime('2026-01-15', '23:30', 'Europe/London', 'Asia/Tokyo'))
      .toEqual({date: '2026-01-16', time: '08:30'});
  });

  it('handles a DST transition and its gap and overlap deterministically', () => {
    expect(convertEventTime('2026-03-08', '01:30', 'America/New_York', 'Europe/London'))
      .toEqual({date: '2026-03-08', time: '06:30'});
    expect(convertEventTime('2026-03-08', '03:30', 'America/New_York', 'Europe/London'))
      .toEqual({date: '2026-03-08', time: '07:30'});
    expect(convertEventTime('2026-03-08', '02:30', 'America/New_York', 'UTC'))
      .toEqual({date: '2026-03-08', time: '07:30'});
    expect(convertEventTime('2026-11-01', '01:30', 'America/New_York', 'UTC'))
      .toEqual({date: '2026-11-01', time: '05:30'});
  });

  it('converts event times and dates for the viewer zone', () => {
    const event = {
      allDay: false,
      startTime: '23:30:00',
      endTime: null,
      timeZone: 'Europe/London'
    };

    expect(formatEventTime(event, 'Asia/Tokyo', '2026-01-15')).toBe('8:30 AM');
    expect(formatEventDateAndTime(event, '2026-01-15', 'Asia/Tokyo'))
      .toBe('Fri 16 Jan 2026 · 8:30 AM');
  });

  it('keeps all-day events on the original date for every viewer zone', () => {
    const event = {allDay: true, startTime: null, endTime: null, timeZone: null};

    for (const zone of ['America/Los_Angeles', 'UTC', 'Asia/Tokyo']) {
      expect(formatEventTime(event, zone)).toBe('All day');
      expect(formatEventDateAndTime(event, '2026-01-15', zone))
        .toBe(`${formatEventDate('2026-01-15')} · All day`);
    }
  });

  it('formats the voting cutoff absolute in the viewer zone', () => {
    const cutoff = '2026-01-15T18:00:00Z';

    expect(formatVotingCutoffAbsolute(cutoff, 'Europe/London')).toBe('Thu 15 Jan 2026, 6:00 PM');
    expect(formatVotingCutoffAbsolute(cutoff, 'America/New_York')).toBe('Thu 15 Jan 2026, 1:00 PM');
    expect(formatVotingCutoffAbsolute(cutoff, 'Asia/Tokyo')).toBe('Fri 16 Jan 2026, 3:00 AM');
  });

  it('interprets cutoff inputs in the member zone', () => {
    expect(cutoffDateTimeFor('2026-01-15', '18:00', 'Asia/Tokyo')?.toISOString())
      .toBe('2026-01-15T09:00:00.000Z');
    expect(cutoffDateTimeFor('2026-01-15', '', 'Asia/Tokyo')?.toISOString())
      .toBe('2026-01-15T14:59:59.999Z');
    expect(cutoffDateTimeFor('2026-01-15', '18:00', 'Not/AZone')).toBeNull();
  });

  it('formats date and time values in the member zone', () => {
    const instant = '2026-01-15T09:00:00.000Z';

    expect(dateValueInZone(instant, 'Asia/Tokyo')).toBe('2026-01-15');
    expect(timeValueInZone(instant, 'Asia/Tokyo')).toBe('18:00');
    expect(dateValueInZone(instant, 'America/New_York')).toBe('2026-01-15');
    expect(timeValueInZone(instant, 'America/New_York')).toBe('04:00');
  });
});


describe('formatClockTime', () => {
  it('formats times of day as 12-hour clock with AM/PM', () => {
    expect(formatClockTime('18:30')).toBe('6:30 PM');
    expect(formatClockTime('19:30:00')).toBe('7:30 PM');
    expect(formatClockTime('00:00')).toBe('12:00 AM');
    expect(formatClockTime('12:00')).toBe('12:00 PM');
    expect(formatClockTime('09:05')).toBe('9:05 AM');
    expect(formatClockTime('23:59:59')).toBe('midnight');
    expect(formatClockTime('23:59:00')).toBe('11:59 PM');
  });

  it('leaves blank or unrecognized values readable', () => {
    expect(formatClockTime(null)).toBe('');
    expect(formatClockTime('not-a-time')).toBe('not-a-time');
    expect(formatClockTime('25:00')).toBe('25:00');
  });
});
