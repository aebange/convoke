import {formatVotingCutoff} from './event-time';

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
