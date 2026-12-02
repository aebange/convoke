import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {HttpErrorResponse} from '@angular/common/http';
import {GroupService} from './group.service';
import {environment} from '../../environments/environment';
import {
  CreateGroupRequest,
  CreateMemberRequest,
  GroupDetail,
  GroupMember
} from '../models/groups/group.models';

describe('GroupService', () => {
  let service: GroupService;
  let httpMock: HttpTestingController;
  const createUrl = `${environment.baseUrl}/api/groups/create`;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [GroupService]
    });
    service = TestBed.inject(GroupService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('sends exactly one POST to /api/groups/create', () => {
    const request: CreateGroupRequest = {
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      memberNames: ['Mike', 'Sarah']
    };

    service.createGroup(request).subscribe();

    const requests = httpMock.match(createUrl);

    expect(requests.length).toBe(1);
    expect(requests[0].request.method).toBe('POST');
    requests[0].flush({} as GroupDetail);
  });

  it('sends only name, password, adminPassphrase and memberNames', () => {
    const request: CreateGroupRequest = {
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      memberNames: ['Mike', 'Sarah']
    };

    service.createGroup(request).subscribe();

    const req = httpMock.expectOne(createUrl);

    expect(req.request.body).toEqual({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      memberNames: ['Mike', 'Sarah']
    });
    expect(Object.keys(req.request.body as object).sort())
      .toEqual(['adminPassphrase', 'memberNames', 'name', 'password']);
    req.flush({} as GroupDetail);
  });

  it('emits the parsed group detail', () => {
    const response: GroupDetail = {
      id: 5014,
      name: 'MIKES-FRIENDS',
      createdAt: '2026-12-01T00:00:00',
      members: [
        {
          id: 5015,
          groupId: 5014,
          displayName: 'Mike',
          avatar: 'default',
          createdAt: '2026-12-01T00:00:00'
        }
      ]
    };
    let result: GroupDetail | undefined;

    service.createGroup({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      memberNames: ['Mike']
    }).subscribe(value => {
      result = value;
    });

    httpMock.expectOne(createUrl).flush(response);

    expect(result).toEqual(response);
  });

  it('fetches the roster from the encoded group URL', () => {
    const response: GroupDetail = {
      id: 5014,
      name: 'My Group',
      createdAt: '2026-12-01T00:00:00',
      members: [{
        id: 5015,
        groupId: 5014,
        displayName: 'Mike',
        avatar: 'default',
        createdAt: '2026-12-01T00:00:00'
      }]
    };
    let result: GroupDetail | undefined;

    service.getGroup('My Group').subscribe(value => {
      result = value;
    });

    const request = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group`);
    expect(request.request.method).toBe('GET');
    request.flush(response);

    expect(result).toEqual(response);
  });

  it('creates a member with only the display name at the encoded group URL', () => {
    const request: CreateMemberRequest = {displayName: 'Mike'};
    const response: GroupMember = {
      id: 5015,
      groupId: 5014,
      displayName: 'Mike',
      avatar: 'default',
      createdAt: '2026-12-01T00:00:00'
    };
    let result: GroupMember | undefined;

    service.createMember('My Group', request).subscribe(value => {
      result = value;
    });

    const httpRequest = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/members`);
    expect(httpRequest.request.method).toBe('POST');
    expect(httpRequest.request.body).toEqual({displayName: 'Mike'});
    expect(Object.keys(httpRequest.request.body as object)).toEqual(['displayName']);
    httpRequest.flush(response);

    expect(result).toEqual(response);
  });

  it('propagates roster fetch errors to the caller', () => {
    let errorResponse: HttpErrorResponse | undefined;

    service.getGroup('My Group').subscribe({
      next: () => fail('expected an error'),
      error: error => {
        errorResponse = error;
      }
    });

    httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group`).flush(
      'Group not found',
      {status: 404, statusText: 'Not Found'}
    );

    expect(errorResponse?.status).toBe(404);
  });

  it('propagates member creation errors to the caller', () => {
    let errorResponse: HttpErrorResponse | undefined;

    service.createMember('My Group', {displayName: 'Mike'}).subscribe({
      next: () => fail('expected an error'),
      error: error => {
        errorResponse = error;
      }
    });

    httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/members`).flush(
      'Member names must be unique',
      {status: 400, statusText: 'Bad Request'}
    );

    expect(errorResponse?.status).toBe(400);
  });
});
