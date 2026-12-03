import {TestBed} from '@angular/core/testing';
import {MemberSessionService} from './member-session.service';
import {GroupMember} from '../models/groups/group.models';

describe('MemberSessionService', () => {
  let service: MemberSessionService;

  const zoe: GroupMember = {
    id: 41,
    groupId: 7,
    displayName: 'Zoe',
    avatar: 'default',
    createdAt: '2026-01-01T00:00:00'
  };

  beforeEach(() => {
    TestBed.configureTestingModule({});
    service = TestBed.inject(MemberSessionService);
  });

  it('publishes the active member and clears it', () => {
    const members: Array<GroupMember | null> = [];
    service.activeMember$.subscribe(member => members.push(member));

    service.setActiveMember(zoe);
    service.clearActiveMember();

    expect(members).toEqual([null, zoe, null]);
  });
});
