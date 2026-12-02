import {TestBed} from '@angular/core/testing';
import {HttpClientTestingModule, HttpTestingController} from '@angular/common/http/testing';
import {GroupHistoryService} from './group-history.service';
import {environment} from '../../environments/environment';
import {GroupHistoryEntry} from '../models/history/group-history-entry.model';

describe('GroupHistoryService', () => {
  let service: GroupHistoryService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [GroupHistoryService]
    });

    service = TestBed.inject(GroupHistoryService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('fetches the authenticated group history from the expected URL', () => {
    const url = `${environment.baseUrl}/api/groups/MyGroup/history`;
    const response: GroupHistoryEntry[] = [{
      id: 1,
      actorName: 'Alice',
      action: 'MEMBER_ADDED',
      details: 'Added Alice',
      createdAt: '2026-01-02T03:04:05'
    }];
    let result: GroupHistoryEntry[] | undefined;

    service.getHistory('MyGroup').subscribe(entries => {
      result = entries;
    });

    const request = httpMock.expectOne(url);
    expect(request.request.method).toBe('GET');
    request.flush(response);

    expect(result).toEqual(response);
  });

  it('encodes group names in the history URL', () => {
    service.getHistory('My Group').subscribe();

    const request = httpMock.expectOne(`${environment.baseUrl}/api/groups/My%20Group/history`);
    expect(request.request.method).toBe('GET');
    request.flush([]);
  });
});
