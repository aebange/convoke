import {Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {
  AdminActionRequest,
  AdminCreateMemberRequest,
  ChangeAdminPassphraseRequest,
  ChangeGroupPasswordRequest,
  CreateGroupRequest,
  CreateMemberRequest,
  GroupDetail,
  GroupMember,
  RenameGroupRequest
} from '../models/groups/group.models';
import {LoginResponse} from './auth.service';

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

  public verifyAdmin(groupName: string, request: AdminActionRequest): Observable<void> {
    return this.http.post<void>(this.adminUrl(groupName, 'verify'), request);
  }

  public renameGroup(groupName: string, request: RenameGroupRequest): Observable<LoginResponse> {
    return this.http.put<LoginResponse>(this.adminUrl(groupName, 'name'), request);
  }

  public changeGroupPassword(groupName: string, request: ChangeGroupPasswordRequest): Observable<LoginResponse> {
    return this.http.put<LoginResponse>(this.adminUrl(groupName, 'password'), request);
  }

  public changeAdminPassphrase(groupName: string, request: ChangeAdminPassphraseRequest): Observable<LoginResponse> {
    return this.http.put<LoginResponse>(this.adminUrl(groupName, 'passphrase'), request);
  }

  public addMemberAsAdmin(groupName: string, request: AdminCreateMemberRequest): Observable<GroupMember> {
    return this.http.post<GroupMember>(this.adminUrl(groupName, 'members'), request);
  }

  public removeMemberAsAdmin(groupName: string, memberId: number, request: AdminActionRequest): Observable<void> {
    return this.http.request<void>(
      'DELETE',
      this.adminUrl(groupName, `members/${memberId}`),
      {body: request}
    );
  }

  public deleteGroupAsAdmin(groupName: string, request: AdminActionRequest): Observable<void> {
    return this.http.request<void>('DELETE', this.adminUrl(groupName), {body: request});
  }

  private adminUrl(groupName: string, suffix?: string): string {
    const encodedGroupName = encodeURIComponent(groupName);
    const base = `${environment.baseUrl}/api/groups/${encodedGroupName}/admin`;
    return suffix ? `${base}/${suffix}` : base;
  }
}
