import {Injectable} from '@angular/core';
import {BehaviorSubject, Observable} from 'rxjs';
import {ActiveMember, GroupMember} from '../models/groups/group.models';

export const MEMBER_KEY = 'convoke.member';

function isPositiveInteger(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value > 0;
}

function parseMember(raw: string): ActiveMember | null {
  try {
    const parsed = JSON.parse(raw) as Record<string, unknown> | null;
    if (parsed === null || typeof parsed !== 'object') {
      return null;
    }

    const {id, groupId, displayName, timeZone} = parsed;
    if (!isPositiveInteger(id) || !isPositiveInteger(groupId)) {
      return null;
    }
    if (typeof displayName !== 'string' || displayName.trim().length === 0) {
      return null;
    }
    if (typeof timeZone !== 'string' || timeZone.trim().length === 0) {
      return null;
    }

    return {id, groupId, displayName, timeZone};
  } catch {
    return null;
  }
}

@Injectable({
  providedIn: 'root'
})
export class MemberSessionService {

  private readonly activeMemberSubject = new BehaviorSubject<ActiveMember | null>(null);

  public readonly activeMember$: Observable<ActiveMember | null> =
    this.activeMemberSubject.asObservable();

  private verified = false;

  public constructor() {
    const raw = localStorage.getItem(MEMBER_KEY);
    if (raw === null) {
      return;
    }

    const stored = parseMember(raw);
    if (stored === null) {
      localStorage.removeItem(MEMBER_KEY);
      return;
    }

    this.activeMemberSubject.next(stored);
  }

  public setActiveMember(member: ActiveMember | GroupMember): void {
    const activeMember: ActiveMember = {
      id: member.id,
      groupId: member.groupId,
      displayName: member.displayName,
      timeZone: member.timeZone
    };
    localStorage.setItem(MEMBER_KEY, JSON.stringify(activeMember));
    this.verified = true;
    this.activeMemberSubject.next(activeMember);
  }

  public clearActiveMember(): void {
    localStorage.removeItem(MEMBER_KEY);
    this.verified = false;
    this.activeMemberSubject.next(null);
  }

  public currentMember(): ActiveMember | null {
    return this.activeMemberSubject.value;
  }

  public isVerified(): boolean {
    return this.verified;
  }

  public markVerified(): void {
    if (this.activeMemberSubject.value !== null) {
      this.verified = true;
    }
  }
}
