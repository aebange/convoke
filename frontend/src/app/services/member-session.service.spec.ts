import {TestBed} from '@angular/core/testing';
import {MemberSessionService, MEMBER_KEY} from './member-session.service';
import {ActiveMember, GroupMember} from '../models/groups/group.models';

describe('MemberSessionService', () => {
  let service: MemberSessionService;

  const zoe: GroupMember = {
    id: 41,
    groupId: 7,
    displayName: 'Zoe',
    avatar: 'default', timeZone: 'UTC',
    createdAt: '2026-01-01T00:00:00'
  };

  const storedZoe: ActiveMember = {id: 41, groupId: 7, displayName: 'Zoe', timeZone: 'UTC'};

  function createService(): MemberSessionService {
    TestBed.configureTestingModule({});
    return TestBed.inject(MemberSessionService);
  }

  function reload(): MemberSessionService {
    TestBed.resetTestingModule();
    return createService();
  }

  beforeEach(() => {
    localStorage.clear();
    TestBed.resetTestingModule();
    service = createService();
  });

  afterEach(() => {
    localStorage.clear();
    TestBed.resetTestingModule();
  });

  it('restores the active member from storage after a reload', () => {
    service.setActiveMember(zoe);

    const reloaded = reload();

    expect(reloaded.currentMember()).toEqual(storedZoe);
    const emitted: Array<ActiveMember | null> = [];
    reloaded.activeMember$.subscribe(member => emitted.push(member));
    expect(emitted[emitted.length - 1]).toEqual(storedZoe);
  });

  it('stores only the id, group id, display name and timezone', () => {
    service.setActiveMember(zoe);

    const raw = localStorage.getItem(MEMBER_KEY);
    expect(raw).not.toBeNull();
    const stored = JSON.parse(raw as string) as Record<string, unknown>;
    expect(Object.keys(stored).sort()).toEqual(['displayName', 'groupId', 'id', 'timeZone']);
    expect(stored['id']).toBe(41);
    expect(stored['groupId']).toBe(7);
    expect(stored['displayName']).toBe('Zoe');
    expect(stored['timeZone']).toBe('UTC');
    expect(localStorage.length).toBe(1);
  });

  it('discards malformed stored members and removes the key', () => {
    const invalidValues = [
      '{not valid json',
      JSON.stringify({id: 41, groupId: 7}),
      JSON.stringify({displayName: 'Zoe', groupId: 7}),
      JSON.stringify({id: 0, groupId: 7, displayName: 'Zoe'}),
      JSON.stringify({id: 41, groupId: -1, displayName: 'Zoe'}),
      JSON.stringify({id: 41, groupId: 7, displayName: '   '}),
      JSON.stringify({id: '41', groupId: 7, displayName: 'Zoe'}),
      JSON.stringify({id: 41, groupId: 7, displayName: 'Zoe'}),
      JSON.stringify({id: 41, groupId: 7, displayName: 'Zoe', timeZone: '   '}),
      JSON.stringify({id: 41, groupId: 7, displayName: 'Zoe', timeZone: 42})
    ];

    for (const raw of invalidValues) {
      localStorage.clear();
      localStorage.setItem(MEMBER_KEY, raw);

      const reloaded = reload();

      expect(reloaded.currentMember()).toBeNull();
      expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    }
  });

  it('round-trips the timeZone in the stored member', () => {
    service.setActiveMember({...zoe, timeZone: 'Europe/London'});

    const reloaded = reload();

    expect(reloaded.currentMember()?.timeZone).toBe('Europe/London');
  });

  it('rejects a stored member without a timeZone', () => {
    localStorage.setItem(MEMBER_KEY, JSON.stringify({id: 41, groupId: 7, displayName: 'Zoe'}));

    const reloaded = reload();

    expect(reloaded.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
  });

  it('clears the active member and the stored entry', () => {
    service.setActiveMember(zoe);

    const emitted: Array<ActiveMember | null> = [];
    service.activeMember$.subscribe(member => emitted.push(member));
    service.clearActiveMember();

    expect(service.currentMember()).toBeNull();
    expect(localStorage.getItem(MEMBER_KEY)).toBeNull();
    expect(emitted[emitted.length - 1]).toBeNull();
  });

  it('treats a restored member as unverified until marked', () => {
    service.setActiveMember(zoe);

    const reloaded = reload();

    expect(reloaded.isVerified()).toBeFalse();

    reloaded.markVerified();

    expect(reloaded.isVerified()).toBeTrue();
  });

  it('treats a member set in this session as verified', () => {
    expect(service.isVerified()).toBeFalse();

    service.setActiveMember(zoe);

    expect(service.isVerified()).toBeTrue();
  });
});
