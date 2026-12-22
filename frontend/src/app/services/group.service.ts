import {Injectable} from '@angular/core';
import {HttpClient, HttpErrorResponse} from '@angular/common/http';
import {Observable, catchError, throwError} from 'rxjs';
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

const DEFAULT_ADMIN_THROTTLE_SECONDS = 60;

export class AdminThrottledError extends Error {
  public constructor(public readonly retryAfterSeconds: number) {
    super('Too many failed attempts');
    this.name = 'AdminThrottledError';
  }
}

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

  public updateMemberTimeZone(groupName: string, memberId: number, timeZone: string): Observable<GroupMember> {
    const encodedGroupName = encodeURIComponent(groupName);
    return this.http.put<GroupMember>(
      `${environment.baseUrl}/api/groups/${encodedGroupName}/members/${memberId}/timezone`,
      {timeZone}
    );
  }

  public verifyAdmin(groupName: string, request: AdminActionRequest): Observable<void> {
    return this.http.post<void>(this.adminUrl(groupName, 'verify'), request).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  public renameGroup(groupName: string, request: RenameGroupRequest): Observable<LoginResponse> {
    return this.http.put<LoginResponse>(this.adminUrl(groupName, 'name'), request).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  public changeGroupPassword(groupName: string, request: ChangeGroupPasswordRequest): Observable<LoginResponse> {
    return this.http.put<LoginResponse>(this.adminUrl(groupName, 'password'), request).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  public changeAdminPassphrase(groupName: string, request: ChangeAdminPassphraseRequest): Observable<LoginResponse> {
    return this.http.put<LoginResponse>(this.adminUrl(groupName, 'passphrase'), request).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  public addMemberAsAdmin(groupName: string, request: AdminCreateMemberRequest): Observable<GroupMember> {
    return this.http.post<GroupMember>(this.adminUrl(groupName, 'members'), request).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  public removeMemberAsAdmin(groupName: string, memberId: number, request: AdminActionRequest): Observable<void> {
    return this.http.request<void>(
      'DELETE',
      this.adminUrl(groupName, `members/${memberId}`),
      {body: request}
    ).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  public deleteGroupAsAdmin(groupName: string, request: AdminActionRequest): Observable<void> {
    return this.http.request<void>('DELETE', this.adminUrl(groupName), {body: request}).pipe(
      catchError((error: HttpErrorResponse) => this.handleAdminError(error))
    );
  }

  private adminUrl(groupName: string, suffix?: string): string {
    const encodedGroupName = encodeURIComponent(groupName);
    const base = `${environment.baseUrl}/api/groups/${encodedGroupName}/admin`;
    return suffix ? `${base}/${suffix}` : base;
  }

  private handleAdminError(error: HttpErrorResponse): Observable<never> {
    if (error.status === 429) {
      return throwError(() => new AdminThrottledError(this.retryAfterSeconds(error)));
    }
    return throwError(() => error);
  }

  private retryAfterSeconds(error: HttpErrorResponse): number {
    const header = error.headers?.get('Retry-After');
    if (!header) {
      return DEFAULT_ADMIN_THROTTLE_SECONDS;
    }
    const seconds = Number(header);
    return Number.isFinite(seconds) && seconds > 0
      ? Math.ceil(seconds)
      : DEFAULT_ADMIN_THROTTLE_SECONDS;
  }
}
