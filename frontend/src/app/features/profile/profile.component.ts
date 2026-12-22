import {Component} from '@angular/core';
import {FormControl, Validators} from '@angular/forms';
import {HttpErrorResponse} from '@angular/common/http';
import {BehaviorSubject, Observable, combineLatest} from 'rxjs';
import {map, startWith} from 'rxjs/operators';
import {ActiveMember} from '../../models/groups/group.models';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {MemberSessionService} from '../../services/member-session.service';
import {TIME_ZONES, browserTimeZone, isKnownTimeZone} from '../../utilities/timezones';

interface ProfileStatus {
  tone: 'success' | 'error';
  message: string;
}

export interface ProfileView {
  member: ActiveMember | null;
  timeZone: string;
  timeZones: readonly string[];
  saving: boolean;
  status: ProfileStatus | null;
  valid: boolean;
}

@Component({
  selector: 'app-profile',
  templateUrl: './profile.component.html',
  styleUrls: ['./profile.component.scss']
})
export class ProfileComponent {

  public readonly timeZones = TIME_ZONES;
  public readonly timeZoneControl: FormControl<string>;
  public readonly view$: Observable<ProfileView>;

  private readonly saving$ = new BehaviorSubject<boolean>(false);
  private readonly status$ = new BehaviorSubject<ProfileStatus | null>(null);

  public constructor(
    private groupService: GroupService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService
  ) {
    this.timeZoneControl = new FormControl(
      this.memberSessionService.currentMember()?.timeZone ?? browserTimeZone(),
      {nonNullable: true, validators: [Validators.required]}
    );
    this.view$ = combineLatest([
      this.memberSessionService.activeMember$,
      this.timeZoneControl.valueChanges.pipe(startWith(this.timeZoneControl.value)),
      this.saving$,
      this.status$
    ]).pipe(
      map(([member, timeZone, saving, status]) => ({
        member,
        timeZone: timeZone || member?.timeZone || browserTimeZone(),
        timeZones: this.timeZones,
        saving,
        status,
        valid: isKnownTimeZone(timeZone)
      }))
    );
  }

  public save(view: ProfileView): void {
    if (view.saving || view.member === null || !view.valid) {
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      this.status$.next({tone: 'error', message: 'Unable to identify the current group.'});
      return;
    }
    this.saving$.next(true);
    this.status$.next(null);
    this.groupService.updateMemberTimeZone(groupName, view.member.id, view.timeZone).subscribe({
      next: updated => {
        this.memberSessionService.setActiveMember(updated);
        this.timeZoneControl.setValue(updated.timeZone, {emitEvent: false});
        this.saving$.next(false);
        this.status$.next({tone: 'success', message: 'Time zone saved.'});
      },
      error: (error: unknown) => {
        this.saving$.next(false);
        this.status$.next({tone: 'error', message: this.errorMessage(error)});
      }
    });
  }

  private errorMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse
      && error.status < 500
      && typeof error.error === 'string'
      && error.error.trim().length > 0) {
      return error.error;
    }
    return 'Unable to save your time zone. Please try again.';
  }
}
