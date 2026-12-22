import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {HttpErrorResponse} from '@angular/common/http';
import {AdminThrottledError, GroupService} from './group.service';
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
      members: [
        {displayName: 'Mike', timeZone: 'Europe/London'},
        {displayName: 'Sarah', timeZone: 'America/New_York'}
      ]
    };

    service.createGroup(request).subscribe();

    const requests = httpMock.match(createUrl);

    expect(requests.length).toBe(1);
    expect(requests[0].request.method).toBe('POST');
    requests[0].flush({} as GroupDetail);
  });

  it('sends only name, password, adminPassphrase and members', () => {
    const request: CreateGroupRequest = {
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      members: [
        {displayName: 'Mike', timeZone: 'Europe/London'},
        {displayName: 'Sarah', timeZone: 'America/New_York'}
      ]
    };

    service.createGroup(request).subscribe();

    const req = httpMock.expectOne(createUrl);

    expect(req.request.body).toEqual({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      members: [
        {displayName: 'Mike', timeZone: 'Europe/London'},
        {displayName: 'Sarah', timeZone: 'America/New_York'}
      ]
    });
    expect(Object.keys(req.request.body as object).sort())
      .toEqual(['adminPassphrase', 'members', 'name', 'password']);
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
          avatar: 'default', timeZone: 'UTC',
          createdAt: '2026-12-01T00:00:00'
        }
      ]
    };
    let result: GroupDetail | undefined;

    service.createGroup({
      name: 'MIKES-FRIENDS',
      password: 'password1',
      adminPassphrase: 'adminpass1',
      members: [{displayName: 'Mike', timeZone: 'Europe/London'}]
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
        avatar: 'default', timeZone: 'UTC',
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

  it('creates a member with the display name and timezone at the encoded group URL', () => {
    const request: CreateMemberRequest = {displayName: 'Mike', timeZone: 'Europe/London'};
    const response: GroupMember = {
      id: 5015,
      groupId: 5014,
      displayName: 'Mike',
      avatar: 'default', timeZone: 'UTC',
      createdAt: '2026-12-01T00:00:00'
    };
    let result: GroupMember | undefined;

    service.createMember('My Group', request).subscribe(value => {
      result = value;
    });

    const httpRequest = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/members`);
    expect(httpRequest.request.method).toBe('POST');
    expect(httpRequest.request.body).toEqual({displayName: 'Mike', timeZone: 'Europe/London'});
    expect(Object.keys(httpRequest.request.body as object).sort()).toEqual(['displayName', 'timeZone']);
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

    service.createMember('My Group', {displayName: 'Mike', timeZone: 'Europe/London'}).subscribe({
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

  it('updates a member timezone at the encoded group URL', () => {
    const response: GroupMember = {
      id: 202,
      groupId: 5014,
      displayName: 'Dana',
      avatar: 'default',
      timeZone: 'America/New_York',
      createdAt: '2026-12-01T00:00:00'
    };
    let result: GroupMember | undefined;

    service.updateMemberTimeZone('My Group', 202, 'America/New_York').subscribe(value => {
      result = value;
    });

    const httpRequest = httpMock.expectOne(
      `${environment.baseUrl}/api/groups/My%20Group/members/202/timezone`);
    expect(httpRequest.request.method).toBe('PUT');
    expect(httpRequest.request.body).toEqual({timeZone: 'America/New_York'});
    httpRequest.flush(response);

    expect(result).toEqual(response);
  });

  it('verifies the admin passphrase with the encoded group URL', () => {
    const request: AdminActionRequest = {adminPassphrase: 'admin456', actorMemberId: 101};

    service.verifyAdmin('My Group', request).subscribe();

    const httpRequest = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/verify`);
    expect(httpRequest.request.method).toBe('POST');
    expect(httpRequest.request.body).toEqual(request);
    httpRequest.flush(null);
  });

  it('renames the group and returns the replacement session', () => {
    const request: RenameGroupRequest = {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newName: 'New Group'
    };
    const response: LoginResponse = {token: 'new-token', groupId: 5014, groupName: 'New Group'};
    let result: LoginResponse | undefined;

    service.renameGroup('Old Group', request).subscribe(value => {
      result = value;
    });

    const httpRequest = httpMock.expectOne(`${environment.baseUrl}/api/groups/Old%20Group/admin/name`);
    expect(httpRequest.request.method).toBe('PUT');
    expect(httpRequest.request.body).toEqual(request);
    httpRequest.flush(response);

    expect(result).toEqual(response);
  });

  it('changes the group password and admin passphrase and returns the replacement session', () => {
    const passwordRequest: ChangeGroupPasswordRequest = {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newPassword: 'newpass123'
    };
    const passphraseRequest: ChangeAdminPassphraseRequest = {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newAdminPassphrase: 'newadmin123'
    };
    const passwordResponse: LoginResponse = {token: 'password-token', groupId: 5014, groupName: 'My Group'};
    const passphraseResponse: LoginResponse = {token: 'passphrase-token', groupId: 5014, groupName: 'My Group'};
    let passwordResult: LoginResponse | undefined;
    let passphraseResult: LoginResponse | undefined;

    service.changeGroupPassword('My Group', passwordRequest).subscribe(value => {
      passwordResult = value;
    });
    service.changeAdminPassphrase('My Group', passphraseRequest).subscribe(value => {
      passphraseResult = value;
    });

    const password = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/password`);
    expect(password.request.method).toBe('PUT');
    expect(password.request.body).toEqual(passwordRequest);
    password.flush(passwordResponse);

    const passphrase = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/passphrase`);
    expect(passphrase.request.method).toBe('PUT');
    expect(passphrase.request.body).toEqual(passphraseRequest);
    passphrase.flush(passphraseResponse);

    expect(passwordResult).toEqual(passwordResponse);
    expect(passphraseResult).toEqual(passphraseResponse);
  });

  it('adds and removes members through admin URLs with the acting member', () => {
    const addRequest: AdminCreateMemberRequest = {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      displayName: 'Dana',
      timeZone: 'Europe/London'
    };
    const actionRequest: AdminActionRequest = {adminPassphrase: 'admin456', actorMemberId: 101};
    const added: GroupMember = {
      id: 202,
      groupId: 5014,
      displayName: 'Dana',
      avatar: 'default', timeZone: 'UTC',
      createdAt: '2026-12-01T00:00:00'
    };
    let result: GroupMember | undefined;

    service.addMemberAsAdmin('My Group', addRequest).subscribe(value => {
      result = value;
    });
    service.removeMemberAsAdmin('My Group', 202, actionRequest).subscribe();

    const add = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/members`);
    expect(add.request.method).toBe('POST');
    expect(add.request.body).toEqual(addRequest);
    add.flush(added);

    const remove = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/members/202`);
    expect(remove.request.method).toBe('DELETE');
    expect(remove.request.body).toEqual(actionRequest);
    remove.flush(null);

    expect(result).toEqual(added);
  });

  it('deletes the group through the admin URL with the acting member', () => {
    const request: AdminActionRequest = {adminPassphrase: 'admin456', actorMemberId: 101};

    service.deleteGroupAsAdmin('My Group', request).subscribe();

    const httpRequest = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin`);
    expect(httpRequest.request.method).toBe('DELETE');
    expect(httpRequest.request.body).toEqual(request);
    httpRequest.flush(null);
  });

  it('maps a 429 admin response to AdminThrottledError with the Retry-After seconds', () => {
    let caught: unknown;

    service.verifyAdmin('My Group', {adminPassphrase: 'admin456', actorMemberId: 101}).subscribe({
      error: error => {
        caught = error;
      }
    });

    httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/verify`).flush('', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: {'Retry-After': '45'}
    });

    expect(caught).toBeInstanceOf(AdminThrottledError);
    if (caught instanceof AdminThrottledError) {
      expect(caught.retryAfterSeconds).toBe(45);
    }
  });

  it('defaults the admin throttle wait when Retry-After is missing or invalid', () => {
    let missing: unknown;
    let invalid: unknown;

    service.deleteGroupAsAdmin('My Group', {adminPassphrase: 'admin456', actorMemberId: 101}).subscribe({
      error: error => {
        missing = error;
      }
    });
    httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin`).flush('', {
      status: 429,
      statusText: 'Too Many Requests'
    });

    service.addMemberAsAdmin('My Group', {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      displayName: 'Dana',
      timeZone: 'Europe/London'
    }).subscribe({
      error: error => {
        invalid = error;
      }
    });
    httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/members`).flush('', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: {'Retry-After': 'soon'}
    });

    expect(missing).toBeInstanceOf(AdminThrottledError);
    if (missing instanceof AdminThrottledError) {
      expect(missing.retryAfterSeconds).toBe(60);
    }
    expect(invalid).toBeInstanceOf(AdminThrottledError);
    if (invalid instanceof AdminThrottledError) {
      expect(invalid.retryAfterSeconds).toBe(60);
    }
  });

  it('leaves non-throttle admin errors as plain HttpErrorResponse', () => {
    let caught: unknown;

    service.renameGroup('My Group', {
      adminPassphrase: 'admin456',
      actorMemberId: 101,
      newName: 'Another'
    }).subscribe({
      error: error => {
        caught = error;
      }
    });

    httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/admin/name`).flush(
      'Incorrect admin passphrase',
      {status: 403, statusText: 'Forbidden'}
    );

    expect(caught).toBeInstanceOf(HttpErrorResponse);
    expect((caught as HttpErrorResponse).status).toBe(403);
  });
});
