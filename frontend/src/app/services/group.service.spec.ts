import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {GroupService} from './group.service';
import {environment} from '../../environments/environment';
import {CreateGroupRequest, GroupDetail} from '../models/groups/group.models';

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
});
