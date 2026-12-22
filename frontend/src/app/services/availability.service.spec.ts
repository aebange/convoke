import {TestBed} from '@angular/core/testing';
import {HTTP_INTERCEPTORS} from '@angular/common/http';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {RouterTestingModule} from '@angular/router/testing';
import {AvailabilityService} from './availability.service';
import {AuthService, TOKEN_KEY} from './auth.service';
import {MemberSessionService} from './member-session.service';
import {AuthInterceptor} from '../interceptors/auth.interceptor';
import {ActiveMember} from '../models/groups/group.models';
import {environment} from '../../environments/environment';

describe('AvailabilityService', () => {
  const GROUP_ID = 7;
  const MEMBER_ID = 41;

  let service: AvailabilityService;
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

    service = TestBed.inject(AvailabilityService);
    httpMock = TestBed.inject(HttpTestingController);
    memberSession = TestBed.inject(MemberSessionService);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
    TestBed.resetTestingModule();
  });

  it('lists availability for the encoded group name and formats dates as local yyyy-MM-dd', () => {
    service.list('My Group', new Date(2026, 11, 24), new Date(2026, 11, 31)).subscribe();

    const request = httpMock.expectOne(candidate =>
      candidate.url === `${groupBase('My Group')}/availability`
      && candidate.params.get('from') === '2026-12-24'
      && candidate.params.get('to') === '2026-12-31');

    expect(request.request.method).toBe('GET');
    request.flush([]);
  });

  it('requests the summary at the summary URL with the from and to params', () => {
    service.summary('My Group', new Date(2026, 2, 10), new Date(2026, 2, 23)).subscribe();

    const request = httpMock.expectOne(candidate =>
      candidate.url === `${groupBase('My Group')}/availability/summary`
      && candidate.params.get('from') === '2026-03-10'
      && candidate.params.get('to') === '2026-03-23');

    expect(request.request.method).toBe('GET');
    request.flush({from: '2026-03-10', to: '2026-03-23', members: []});
  });

  it('sends the viewer timezone when listing availability', () => {
    service.list('My Group', new Date(2026, 2, 10), new Date(2026, 2, 23), 'Asia/Tokyo').subscribe();

    const request = httpMock.expectOne(candidate =>
      candidate.url === `${groupBase('My Group')}/availability`
      && candidate.params.get('from') === '2026-03-10'
      && candidate.params.get('to') === '2026-03-23'
      && candidate.params.get('viewerTimeZone') === 'Asia/Tokyo');

    expect(request.request.method).toBe('GET');
    request.flush([]);
  });

  it('sends the viewer timezone when requesting the summary', () => {
    service.summary('My Group', new Date(2026, 2, 10), new Date(2026, 2, 23), 'Europe/London').subscribe();

    const request = httpMock.expectOne(candidate =>
      candidate.url === `${groupBase('My Group')}/availability/summary`
      && candidate.params.get('from') === '2026-03-10'
      && candidate.params.get('to') === '2026-03-23'
      && candidate.params.get('viewerTimeZone') === 'Europe/London');

    expect(request.request.method).toBe('GET');
    request.flush({from: '2026-03-10', to: '2026-03-23', members: []});
  });

  it('does not send date parameters when no range is given', () => {
    service.list('MyGroup').subscribe();

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/availability`);
    expect(request.request.params.keys().length).toBe(0);
    request.flush([]);
  });

  it('posts a new entry and carries the acting member through the interceptor', () => {
    const zoe: ActiveMember = {id: MEMBER_ID, groupId: GROUP_ID, displayName: 'Zoe', timeZone: 'UTC'};
    memberSession.setActiveMember(zoe);

    service.create('MyGroup', 42, {kind: 'DAY', date: '2026-12-24'}).subscribe();

    const request = httpMock.expectOne(`${groupBase('MyGroup')}/members/42/availability`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('X-Convoke-Member')).toBe(String(MEMBER_ID));
    request.flush({});
  });

  it('puts updates and deletes entries at the member and entry URL', () => {
    service.update('MyGroup', 42, 9, {kind: 'DAY', status: 'BUSY', date: '2026-12-24'}).subscribe();

    const updateRequest = httpMock.expectOne(`${groupBase('MyGroup')}/members/42/availability/9`);
    expect(updateRequest.request.method).toBe('PUT');
    updateRequest.flush({});

    service.delete('MyGroup', 42, 9).subscribe();

    const deleteRequest = httpMock.expectOne(`${groupBase('MyGroup')}/members/42/availability/9`);
    expect(deleteRequest.request.method).toBe('DELETE');
    deleteRequest.flush(null);
  });
});
