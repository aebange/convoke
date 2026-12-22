import {TestBed} from '@angular/core/testing';
import {HTTP_INTERCEPTORS} from '@angular/common/http';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {RouterTestingModule} from '@angular/router/testing';
import {EventsService} from './events.service';
import {AuthService, TOKEN_KEY} from './auth.service';
import {MemberSessionService} from './member-session.service';
import {AuthInterceptor} from '../interceptors/auth.interceptor';
import {ActiveMember} from '../models/groups/group.models';
import {EventSummary, UpdateEventRequest} from '../models/events/event.models';
import {environment} from '../../environments/environment';

describe('EventsService', () => {
  const GROUP_ID = 7;
  const MEMBER_ID = 41;

  let service: EventsService;
  let httpMock: HttpTestingController;
  let memberSession: MemberSessionService;

  function groupBase(name: string): string {
    return `${environment.baseUrl}/api/groups/${encodeURIComponent(name)}`;
  }

  function tokenFor(groupId: number): string {
    const payload = btoa(JSON.stringify({
      sub: 'Group',
      groupId,
      groupName: 'MyGroup',
      exp: Math.floor(Date.now() / 1000) + 3600
    }))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');

    return `test-header.${payload}.test-signature`;
  }

  const event: EventSummary = {
    id: 12,
    title: 'Games night',
    description: 'Bring snacks',
    status: 'PROPOSED',
    location: 'The Blue Door',
    allDay: false,
    startTime: '19:30:00',
    endTime: '22:00:00',
    timeZone: 'UTC',
    createdById: MEMBER_ID,
    createdByName: 'Zoe',
    createdAt: '2026-12-13T18:30:00',
    votingConfig: null,
    dates: [],
    defaultDateId: null,
    confirmedDateId: null,
    confirmedAt: null,
    resolutionMethod: null,
    leadingDateId: null,
    cancelledAt: null,
    cancelledBy: null,
    archived: false,
    rsvps: []
  };

  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem(TOKEN_KEY, tokenFor(GROUP_ID));
    TestBed.resetTestingModule();

    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule, RouterTestingModule],
      providers: [
        {provide: HTTP_INTERCEPTORS, useClass: AuthInterceptor, multi: true}
      ]
    });

    service = TestBed.inject(EventsService);
    httpMock = TestBed.inject(HttpTestingController);
    memberSession = TestBed.inject(MemberSessionService);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
    TestBed.resetTestingModule();
  });

  it('lists events for the encoded group name with the bearer token', () => {
    service.list('My Group').subscribe();

    const request = httpMock.expectOne(`${groupBase('My Group')}/events`);
    expect(request.request.method).toBe('GET');
    expect(request.request.headers.get('Authorization')).toContain('Bearer ');
    request.flush([event]);
  });

  it('gets one event by id', () => {
    let result: EventSummary | undefined;

    service.get('MyGroup', event.id).subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events/12`);
    expect(request.request.method).toBe('GET');
    request.flush(event);

    expect(result).toEqual(event);
  });

  it('posts a new event and carries the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    let result: EventSummary | undefined;

    service.create('MyGroup', {
      title: 'Games night',
      description: 'Bring snacks',
      location: 'The Blue Door',
      allDay: false,
      startTime: '19:30',
      endTime: '22:00'
    }).subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(request.request.body).toEqual({
      title: 'Games night',
      description: 'Bring snacks',
      location: 'The Blue Door',
      allDay: false,
      startTime: '19:30',
      endTime: '22:00'
    });
    request.flush(event);

    expect(result).toEqual(event);
  });

  it('posts the votingConfig block as given', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);

    service.create('MyGroup', {
      title: 'Games night',
      votingConfig: {
        votingCutoff: '2026-12-20T18:00:00Z',
        responseOptions: ['Yes', 'Maybe', 'No'],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false,
        consensusRule: 'ALL_YES',
        earlyEndEnabled: false,
        tieBreak: 'LATEST'
      }
    }).subscribe();

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(request.request.body).toEqual({
      title: 'Games night',
      votingConfig: {
        votingCutoff: '2026-12-20T18:00:00Z',
        responseOptions: ['Yes', 'Maybe', 'No'],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false,
        consensusRule: 'ALL_YES',
        earlyEndEnabled: false,
        tieBreak: 'LATEST'
      }
    });
    request.flush(event);
  });

  it('adds a candidate date with the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    let result: EventSummary | undefined;

    service.addDate('MyGroup', event.id, '2026-12-20').subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events/12/dates`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(request.request.body).toEqual({date: '2026-12-20'});
    request.flush(event);

    expect(result).toEqual(event);
  });

  it('casts a vote for a date with the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    let result: EventSummary | undefined;

    service.vote('MyGroup', event.id, 99, 3).subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events/12/dates/99/vote`);
    expect(request.request.method).toBe('PUT');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(request.request.body).toEqual({optionId: 3});
    request.flush(event);

    expect(result).toEqual(event);
  });

  it('sends an RSVP with the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    const confirmed: EventSummary = {
      ...event,
      status: 'CONFIRMED',
      rsvps: [{memberId: MEMBER_ID, memberName: 'Zoe', status: 'GOING', guestCount: 2}]
    };
    let result: EventSummary | undefined;

    service.rsvp('MyGroup', event.id, {status: 'GOING', guestCount: 2}).subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events/12/rsvp`);
    expect(request.request.method).toBe('PUT');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(request.request.body).toEqual({status: 'GOING', guestCount: 2});
    request.flush(confirmed);

    expect(result).toEqual(confirmed);
  });

  it('posts a manual date confirmation with the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    const confirmed: EventSummary = {
      ...event,
      status: 'CONFIRMED',
      confirmedDateId: 99,
      confirmedAt: '2026-12-14T10:15:00Z',
      resolutionMethod: 'MANUAL'
    };
    let result: EventSummary | undefined;

    service.confirm('MyGroup', event.id, 99).subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events/12/confirm`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(request.request.body).toEqual({dateId: 99});
    request.flush(confirmed);

    expect(result).toEqual(confirmed);
  });

  it('updates an event with the request body and acknowledgement through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    const request: UpdateEventRequest = {
      title: 'Games night 2',
      description: 'Bring snacks',
      location: 'The Blue Door',
      allDay: true,
      votingConfig: {
        votingCutoff: '2027-12-20T18:00:00Z',
        responseOptions: ['In', 'Out'],
        resolutionMode: 'MANUAL',
        membersCanAddDates: false,
        consensusRule: 'ALL_YES',
        earlyEndEnabled: false,
        tieBreak: 'LATEST'
      },
      acknowledgeVoteReset: true
    };
    let result: EventSummary | undefined;

    service.update('MyGroup', event.id, request).subscribe(value => {
      result = value;
    });

    const httpRequest = httpMock.expectOne(`${groupBase('MyGroup')}/events/12`);
    expect(httpRequest.request.method).toBe('PUT');
    expect(httpRequest.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    expect(httpRequest.request.body).toEqual(request);
    httpRequest.flush(event);

    expect(result).toEqual(event);
  });

  it('updates details without an acknowledgement when none was requested', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    const request: UpdateEventRequest = {
      title: 'Games night 2',
      description: null,
      location: null,
      allDay: true,
      startTime: null,
      endTime: null
    };

    service.update('My Group', event.id, request).subscribe();

    const httpRequest = httpMock.expectOne(`${groupBase('My Group')}/events/12`);
    expect(httpRequest.request.method).toBe('PUT');
    expect(httpRequest.request.body).toEqual(request);
    expect(httpRequest.request.body.acknowledgeVoteReset).toBeUndefined();
    httpRequest.flush(event);
  });

  it('cancels an event with the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);
    const cancelled: EventSummary = {
      ...event,
      status: 'CANCELLED',
      cancelledAt: '2026-12-14T10:15:00Z',
      cancelledBy: 'Zoe',
      archived: false
    };
    let result: EventSummary | undefined;

    service.cancel('MyGroup', event.id).subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/events/12/cancel`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    request.flush(cancelled);

    expect(result).toEqual(cancelled);
  });
});
