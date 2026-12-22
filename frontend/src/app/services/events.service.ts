import {Injectable} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {environment} from '../../environments/environment';
import {
  AddEventDateRequest,
  CastVoteRequest,
  ConfirmEventDateRequest,
  CreateEventRequest,
  EventSummary,
  SaveRsvpRequest,
  UpdateEventRequest
} from '../models/events/event.models';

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

  public addDate(groupName: string, eventId: number, date: string): Observable<EventSummary> {
    const body: AddEventDateRequest = {date};
    return this.http.post<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}/dates`,
      body
    );
  }

  public vote(groupName: string, eventId: number, dateId: number, optionId: number): Observable<EventSummary> {
    const body: CastVoteRequest = {optionId};
    return this.http.put<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}/dates/${dateId}/vote`,
      body
    );
  }

  public confirm(groupName: string, eventId: number, dateId: number): Observable<EventSummary> {
    const body: ConfirmEventDateRequest = {dateId};
    return this.http.post<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}/confirm`,
      body
    );
  }

  public update(groupName: string, eventId: number,
                request: UpdateEventRequest): Observable<EventSummary> {
    return this.http.put<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}`,
      request
    );
  }

  public cancel(groupName: string, eventId: number): Observable<EventSummary> {
    return this.http.post<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}/cancel`,
      {}
    );
  }

  public rsvp(groupName: string, eventId: number, request: SaveRsvpRequest): Observable<EventSummary> {
    return this.http.put<EventSummary>(
      `${environment.baseUrl}/api/groups/${encodeURIComponent(groupName)}/events/${eventId}/rsvp`,
      request
    );
  }
}
