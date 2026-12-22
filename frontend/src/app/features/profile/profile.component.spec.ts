import {ComponentFixture, TestBed} from '@angular/core/testing';
import {CommonModule} from '@angular/common';
import {FormsModule, ReactiveFormsModule} from '@angular/forms';
import {HttpErrorResponse} from '@angular/common/http';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {MatDatepickerModule} from '@angular/material/datepicker';
import {MatNativeDateModule} from '@angular/material/core';
import {MatDialog} from '@angular/material/dialog';
import {BehaviorSubject, of, throwError} from 'rxjs';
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
  let groupService: jasmine.SpyObj<GroupService>;
  let activeMemberSubject: BehaviorSubject<ActiveMember | null>;
  let setActiveMember: jasmine.Spy;
  const activeMember: ActiveMember = {
    id: 1, groupId: 1, displayName: 'Alice', timeZone: 'Europe/London'
  };

  beforeEach(() => {
    const members: GroupMember[] = [
      {
        id: 1, groupId: 1, displayName: 'Alice', avatar: 'default',
        timeZone: 'Europe/London', createdAt: '2026-01-01T00:00:00'
      }
    ];
    activeMemberSubject = new BehaviorSubject<ActiveMember | null>(activeMember);
    setActiveMember = jasmine.createSpy('setActiveMember').and.callFake((member: ActiveMember) => {
      activeMemberSubject.next(member);
    });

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
        endTime: null,
        endDate: null,
        endDayOfWeek: null,
        timeZone: null
      }
    ] as AvailabilityEntry[]));
    availabilityService.create.and.returnValue(of({} as AvailabilityEntry));
    availabilityService.update.and.returnValue(of({} as AvailabilityEntry));
    availabilityService.delete.and.returnValue(of(undefined));

    groupService = jasmine.createSpyObj<GroupService>('GroupService', ['getGroup', 'updateMemberTimeZone']);
    groupService.getGroup.and.returnValue(of({
      id: 1,
      name: 'MyGroup',
      createdAt: '2026-01-01T00:00:00',
      members
    } as GroupDetail));
    groupService.updateMemberTimeZone.and.returnValue(of({
      ...members[0], timeZone: 'America/New_York'
    }));

    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);

    TestBed.configureTestingModule({
      declarations: [ProfileComponent, AvailabilityComponent],
      imports: [CommonModule, FormsModule, ReactiveFormsModule, NoopAnimationsModule, MatDatepickerModule, MatNativeDateModule],
      providers: [
        {provide: AvailabilityService, useValue: availabilityService},
        {provide: GroupService, useValue: groupService},
        {provide: AuthService, useValue: {claims: () => ({groupName: 'MyGroup'})} as unknown as AuthService},
        {
          provide: MemberSessionService,
          useValue: {
            activeMember$: activeMemberSubject.asObservable(),
            currentMember: () => activeMemberSubject.value,
            setActiveMember
          }
        },
        {provide: MatDialog, useValue: dialog}
      ]
    });

    fixture = TestBed.createComponent(ProfileComponent);
    fixture.detectChanges();
  });

  function timeZoneSelect(): HTMLSelectElement {
    const select = fixture.nativeElement.querySelector('[data-testid="profile-timezone"]') as HTMLSelectElement;
    expect(select).not.toBeNull();
    return select;
  }

  function saveButton(): HTMLButtonElement {
    const button = fixture.nativeElement.querySelector('[data-testid="profile-save"]') as HTMLButtonElement;
    expect(button).not.toBeNull();
    return button;
  }

  it('renders the Profile heading and not the old availability page heading', () => {
    const text = fixture.nativeElement.textContent;

    expect(text).toContain('Profile');
    expect(text).not.toContain('See when everyone in your group is free or busy.');
  });

  it('renders the member name and current timezone in the select', () => {
    expect(fixture.nativeElement.querySelector('[data-testid="profile-member-name"]')?.textContent)
      .toContain('Alice');
    expect(timeZoneSelect().value).toBe('Europe/London');
  });

  it('saves the chosen timezone on submit and renders the success message', () => {
    const select = timeZoneSelect();
    select.value = 'America/New_York';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    expect(groupService.updateMemberTimeZone).not.toHaveBeenCalled();

    saveButton().click();
    fixture.detectChanges();

    expect(groupService.updateMemberTimeZone).toHaveBeenCalledWith('MyGroup', 1, 'America/New_York');
    expect(setActiveMember).toHaveBeenCalledWith({
      id: 1, groupId: 1, displayName: 'Alice', avatar: 'default',
      timeZone: 'America/New_York', createdAt: '2026-01-01T00:00:00'
    });
    expect(fixture.nativeElement.querySelector('[data-testid="profile-status"]')?.textContent)
      .toContain('Time zone saved.');
  });

  it('renders the server error when saving fails', () => {
    groupService.updateMemberTimeZone.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 400,
      error: 'Invalid timezone'
    })));
    const select = timeZoneSelect();
    select.value = 'UTC';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    saveButton().click();
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-testid="profile-status"]')?.textContent)
      .toContain('Invalid timezone');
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
