import {Injectable} from '@angular/core';
import {BehaviorSubject, Observable} from 'rxjs';
import {GroupMember} from '../models/groups/group.models';

@Injectable({
  providedIn: 'root'
})
export class MemberSessionService {

  private readonly activeMemberSubject = new BehaviorSubject<GroupMember | null>(null);

  public readonly activeMember$: Observable<GroupMember | null> =
    this.activeMemberSubject.asObservable();

  public setActiveMember(member: GroupMember): void {
    this.activeMemberSubject.next(member);
  }

  public clearActiveMember(): void {
    this.activeMemberSubject.next(null);
  }
}
