import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {MatDatepickerModule} from '@angular/material/datepicker';
import {MatNativeDateModule} from '@angular/material/core';
import {MatDialog} from '@angular/material/dialog';
import {BehaviorSubject, of} from 'rxjs';
import {ProfileComponent} from './profile.component';
import {AvailabilityComponent} from '../availability/availability.component';
import {AvailabilityService} from '../../services/availability.service';
import {GroupService} from '../../services/group.service';
import {AuthService} from '../../services/auth.service';
import {MemberSessionService} from '../../services/member-session.service';
import {ActiveMember, GroupDetail, GroupMember} from '../../models/groups/group.models';
import {AvailabilityEntry} from '../../models/availability/availability.models';

describe('ProfileComponent', () => {
  let fixture: ComponentFixture<ProfileComponent>;

  beforeEach(() => {
    const members: GroupMember[] = [
      {id: 1, groupId: 1, displayName: 'Alice', avatar: 'default', createdAt: '2026-01-01T00:00:00'}
    ];
    const activeMember: ActiveMember = {id: 1, groupId: 1, displayName: 'Alice'};
    const activeMember$ = new BehaviorSubject<ActiveMember | null>(activeMember);

    const availabilityService = jasmine.createSpyObj<AvailabilityService>(
      'AvailabilityService', ['list', 'create', 'update', 'delete']);
    availabilityService.list.and.returnValue(of([
      {
        id: 1,
        memberId: 1,
        displayName: 'Alice',
        kind: 'DAY',
        status: 'FREE',
        date: '2026-12-24',
        dayOfWeek: null,
        startTime: null,
        endTime: null
      }
    ] as AvailabilityEntry[]));
    availabilityService.create.and.returnValue(of({} as AvailabilityEntry));
    availabilityService.update.and.returnValue(of({} as AvailabilityEntry));
    availabilityService.delete.and.returnValue(of(undefined));

    const groupService = jasmine.createSpyObj<GroupService>('GroupService', ['getGroup']);
    groupService.getGroup.and.returnValue(of({
      id: 1,
      name: 'MyGroup',
      createdAt: '2026-01-01T00:00:00',
      members
    } as GroupDetail));

    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);

    TestBed.configureTestingModule({
      declarations: [ProfileComponent, AvailabilityComponent],
      imports: [CommonModule, NoopAnimationsModule, MatDatepickerModule, MatNativeDateModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {provide: GroupService, useValue: groupService},
        {provide: AuthService, useValue: {claims: () => ({groupName: 'MyGroup'})} as unknown as AuthService},
        {
          provide: MemberSessionService,
          useValue: {activeMember$: activeMember$.asObservable(), currentMember: () => activeMember$.value}
        },
        {provide: MatDialog, useValue: dialog}
      ]
    });

    fixture = TestBed.createComponent(ProfileComponent);
    fixture.detectChanges();
  });

  it('renders the Profile heading and not the old availability page heading', () => {
    const text = fixture.nativeElement.textContent;

    expect(text).toContain('Profile');
    expect(text).not.toContain('See when everyone in your group is free or busy.');
  });

  it('hosts the availability sections with the member picker, calendar, time block and weekly row', () => {
    const root: HTMLElement = fixture.nativeElement;

    expect(root.querySelector('[data-testid="availability-picker"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="availability-member-select"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="availability-calendar"]')).not.toBeNull();
    expect(root.querySelector('mat-calendar')).not.toBeNull();
    expect(root.querySelector('[data-testid="availability-time-block"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="availability-weekly"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="weekly-toggle-1"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="availability-member"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="availability-member-name"]')?.textContent).toContain('Alice');
  });
});
