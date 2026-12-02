import {Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {
  CreateGroupRequest,
  CreateMemberRequest,
  GroupDetail,
  GroupMember
} from '../models/groups/group.models';

@Injectable({
  providedIn: 'root'
})
export class GroupService {

  public constructor(private http: HttpClient) {
  }

  public createGroup(request: CreateGroupRequest): Observable<GroupDetail> {
    return this.http.post<GroupDetail>(`${environment.baseUrl}/api/groups/create`, request);
  }

  public getGroup(groupName: string): Observable<GroupDetail> {
    const encodedGroupName = encodeURIComponent(groupName);
    return this.http.get<GroupDetail>(`${environment.baseUrl}/api/groups/${encodedGroupName}`);
  }

  public createMember(groupName: string, request: CreateMemberRequest): Observable<GroupMember> {
    const encodedGroupName = encodeURIComponent(groupName);
    return this.http.post<GroupMember>(
      `${environment.baseUrl}/api/groups/${encodedGroupName}/members`,
      request
    );
  }
}
