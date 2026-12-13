import {Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {CreateEventRequest, EventSummary} from '../models/events/event.models';

@Injectable({
  providedIn: 'root'
})
export class EventsService {

  public constructor(private http: HttpClient) {
  }

  public list(groupName: string): Observable<EventSummary[]> {
    return this.http.get<EventSummary[]>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events`
    );
  }

  public get(groupName: string, eventId: number): Observable<EventSummary> {
    return this.http.get<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}`
    );
  }

  public create(groupName: string, request: CreateEventRequest): Observable<EventSummary> {
    return this.http.post<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events`,
      request
    );
  }
}
