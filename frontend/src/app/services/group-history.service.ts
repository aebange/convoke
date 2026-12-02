import {Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {GroupHistoryEntry} from '../models/history/group-history-entry.model';

@Injectable({
  providedIn: 'root'
})
export class GroupHistoryService {

  public constructor(private http: HttpClient) {
  }

  public getHistory(groupName: string): Observable<GroupHistoryEntry[]> {
    const encodedGroupName = encodeURIComponent(groupName);
    return this.http.get<GroupHistoryEntry[]>(
      `${environment.baseUrl}/api/groups/${encodedGroupName}/history`
    );
  }
}
