import {Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {CreateGroupRequest, GroupDetail} from '../models/groups/group.models';

@Injectable({
  providedIn: 'root'
})
export class GroupService {

  public constructor(private http: HttpClient) {
  }

  public createGroup(request: CreateGroupRequest): Observable<GroupDetail> {
    return this.http.post<GroupDetail>(`${environment.baseUrl}/api/groups/create`, request);
  }
}
