import {Injectable} from '@angular/core';
import {HttpClient, HttpParams} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {
  AvailabilityEntry,
  AvailabilitySummary,
  SaveAvailability
} from '../models/availability/availability.models';

@Injectable({
  providedIn: 'root'
})
export class AvailabilityService {

  public constructor(private http: HttpClient) {
  }

  public list(groupName: string,
              from?: Date | string,
              to?: Date | string,
              viewerTimeZone?: string): Observable<AvailabilityEntry[]> {
    let params = new HttpParams();
    if (from !== undefined) {
      params = params.set('from', formatLocalDate(from));
    }
    if (to !== undefined) {
      params = params.set('to', formatLocalDate(to));
    }
    if (viewerTimeZone !== undefined) {
      params = params.set('viewerTimeZone', viewerTimeZone);
    }

    return this.http.get<AvailabilityEntry[]>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/availability`,
      {params}
    );
  }

  public summary(groupName: string,
                 from: Date | string,
                 to: Date | string,
                 viewerTimeZone?: string): Observable<AvailabilitySummary> {
    let params = new HttpParams()
      .set('from', formatLocalDate(from))
      .set('to', formatLocalDate(to));
    if (viewerTimeZone !== undefined) {
      params = params.set('viewerTimeZone', viewerTimeZone);
    }

    return this.http.get<AvailabilitySummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/availability/summary`,
      {params}
    );
  }

  public create(groupName: string, memberId: number, body: SaveAvailability): Observable<AvailabilityEntry> {
    return this.http.post<AvailabilityEntry>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/members/${memberId}/availability`,
      body
    );
  }

  public update(groupName: string,
                memberId: number,
                entryId: number,
                body: SaveAvailability): Observable<AvailabilityEntry> {
    return this.http.put<AvailabilityEntry>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/members/${memberId}/availability/${entryId}`,
      body
    );
  }

  public delete(groupName: string, memberId: number, entryId: number): Observable<void> {
    return this.http.delete<void>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/members/${memberId}/availability/${entryId}`
    );
  }
}

function formatLocalDate(value: Date | string): string {
  if (typeof value === 'string') {
    return value;
  }

  const year = value.getFullYear();
  const month = String(value.getMonth() + 1).padStart(2, '0');
  const day = String(value.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}
