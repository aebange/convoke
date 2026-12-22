import {Component} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {
  AbstractControl,
  FormArray,
  FormBuilder,
  FormControl,
  FormGroup,
  ValidationErrors,
  ValidatorFn,
  Validators
} from '@angular/forms';
import {ActivatedRoute, ParamMap, Router} from '@angular/router';
import {combineLatest, Observable, of, Subject} from 'rxjs';
import {catchError, map, shareReplay, startWith, switchMap, tap} from 'rxjs/operators';
import {AuthService} from '../../../services/auth.service';
import {EventsService} from '../../../services/events.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {
  ConsensusRule,
  EventSummary,
  ResolutionMode,
  TieBreak,
  UpdateEventRequest
} from '../../../models/events/event.models';
import {
  cutoffDateTimeFor,
  dateValueInZone,
  formatVotingCutoffAbsolute,
  timeValueInZone
} from '../../../utilities/event-time';
import {browserTimeZone} from '../../../utilities/timezones';
import {nonBlank} from '../../../utilities/validators';

const TITLE_MAX_LENGTH = 200;
const DESCRIPTION_MAX_LENGTH = 2000;
const LOCATION_MAX_LENGTH = 200;
const MIN_VOTE_OPTIONS = 2;
const MAX_VOTE_OPTIONS = 6;
const MAX_VOTE_OPTION_LENGTH = 40;

interface EventEditLoadState {
  event: EventSummary | null;
  loading: boolean;
  failed: boolean;
  notFound: boolean;
}

function timeShapeValidator(group: AbstractControl): ValidationErrors | null {
  const allDay = group.get('allDay')?.value === true;
  if (allDay) {
    return null;
  }

  const startTime = group.get('startTime')?.value as string | null;
  const endTime = group.get('endTime')?.value as string | null;

  if (!startTime) {
    return {startTimeRequired: true};
  }
  if (endTime && endTime <= startTime) {
    return {endTimeNotAfterStart: true};
  }
  return null;
}

function trimmedMaxLength(max: number): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value.trim() : '';
    return value.length > max
      ? {maxlength: {requiredLength: max, actualLength: value.length}}
      : null;
  };
}

function responseOptionsValidator(array: AbstractControl): ValidationErrors | null {
  const values = (array as FormArray).controls
    .map(control => typeof control.value === 'string' ? control.value.trim() : '');
  const errors: ValidationErrors = {};

  if (values.length < MIN_VOTE_OPTIONS) {
    errors['minOptions'] = true;
  } else if (values.length > MAX_VOTE_OPTIONS) {
    errors['maxOptions'] = true;
  }

  const normalized = values.filter(value => value.length > 0).map(value => value.toLowerCase());
  if (new Set(normalized).size !== normalized.length) {
    errors['duplicateOptions'] = true;
  }

  return Object.keys(errors).length > 0 ? errors : null;
}

@Component({
  selector: 'app-event-edit',
  templateUrl: './event-edit.component.html',
  styleUrls: ['./event-edit.component.scss']
})
export class EventEditComponent {

  public readonly form: FormGroup;
  public readonly state$: Observable<EventEditLoadState>;
  public readonly groupId: number | null;
  public readonly memberZone$: Observable<string>;
  public saving = false;
  public saveError: string | null = null;
  public pendingVoteResetCount: number | null = null;

  private readonly reloadRequests$ = new Subject<void>();
  private currentEvent: EventSummary | null = null;
  private savedResponseOptions: string[] = [];
  private savedCutoffIso: string | null = null;
  private baselineCutoffDate: string | null = null;
  private baselineCutoffTime: string | null = null;
  private savedVoteCount = 0;

  public constructor(
    private formBuilder: FormBuilder,
    private route: ActivatedRoute,
    private eventsService: EventsService,
    private authService: AuthService,
    private router: Router,
    private memberSessionService: MemberSessionService
  ) {
    const claims = this.authService.claims();
    this.groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;
    this.memberZone$ = this.memberSessionService.activeMember$.pipe(
      map(member => member?.timeZone ?? browserTimeZone())
    );

    this.form = this.formBuilder.group({
      title: ['', [Validators.required, nonBlank(), trimmedMaxLength(TITLE_MAX_LENGTH)]],
      description: ['', [trimmedMaxLength(DESCRIPTION_MAX_LENGTH)]],
      location: ['', [trimmedMaxLength(LOCATION_MAX_LENGTH)]],
      allDay: [true],
      startTime: [''],
      endTime: [''],
      votingConfig: this.formBuilder.group({
        votingCutoff: [''],
        votingCutoffTime: [''],
        responseOptions: this.formBuilder.array([], responseOptionsValidator),
        resolutionMode: ['AUTOMATIC'],
        membersCanAddDates: [true],
        consensusRule: ['MOST_VOTES'],
        earlyEndEnabled: [true],
        tieBreak: ['EARLIEST']
      }, {validators: (group: AbstractControl) => this.cutoffValidator(group)})
    }, {validators: timeShapeValidator});

    this.votingConfigGroup.disable({emitEvent: false});
    this.startTimeControl.disable({emitEvent: false});
    this.endTimeControl.disable({emitEvent: false});
    this.resolutionModeControl.valueChanges.subscribe(() => this.syncEarlyEndDisabled());

    this.state$ = combineLatest([
      this.route.paramMap,
      this.reloadRequests$.pipe(startWith(null))
    ]).pipe(
      switchMap(([params]: [ParamMap, void | null]) => this.loadEvent(params.get('eventId'))),
      tap((state: EventEditLoadState) => {
        if (state.event !== null) {
          this.prefillForm(state.event);
        }
      }),
      shareReplay({bufferSize: 1, refCount: true})
    );
  }

  public get titleControl(): FormControl {
    return this.form.get('title') as FormControl;
  }

  public get descriptionControl(): FormControl {
    return this.form.get('description') as FormControl;
  }

  public get locationControl(): FormControl {
    return this.form.get('location') as FormControl;
  }

  public get allDayControl(): FormControl {
    return this.form.get('allDay') as FormControl;
  }

  public get startTimeControl(): FormControl {
    return this.form.get('startTime') as FormControl;
  }

  public get endTimeControl(): FormControl {
    return this.form.get('endTime') as FormControl;
  }

  public get votingConfigGroup(): FormGroup {
    return this.form.get('votingConfig') as FormGroup;
  }

  public get votingCutoffControl(): FormControl {
    return this.votingConfigGroup.get('votingCutoff') as FormControl;
  }

  public get votingCutoffTimeControl(): FormControl {
    return this.votingConfigGroup.get('votingCutoffTime') as FormControl;
  }

  public get responseOptionsArray(): FormArray {
    return this.votingConfigGroup.get('responseOptions') as FormArray;
  }

  public get resolutionModeControl(): FormControl {
    return this.votingConfigGroup.get('resolutionMode') as FormControl;
  }

  public get membersCanAddDatesControl(): FormControl {
    return this.votingConfigGroup.get('membersCanAddDates') as FormControl;
  }

  public get consensusRuleControl(): FormControl {
    return this.votingConfigGroup.get('consensusRule') as FormControl;
  }

  public get earlyEndEnabledControl(): FormControl {
    return this.votingConfigGroup.get('earlyEndEnabled') as FormControl;
  }

  public get tieBreakControl(): FormControl {
    return this.votingConfigGroup.get('tieBreak') as FormControl;
  }

  public get isManualMode(): boolean {
    return this.resolutionModeControl.value === 'MANUAL';
  }

  public get minDate(): string {
    return dateValueInZone(new Date(), this.currentMemberZone());
  }

  public get descriptionLength(): number {
    const value = this.descriptionControl.value;
    return typeof value === 'string' ? value.length : 0;
  }

  public retry(): void {
    this.reloadRequests$.next();
  }

  public titleErrorMessage(): string {
    return this.titleControl.hasError('maxlength')
      ? `The title must be ${TITLE_MAX_LENGTH} characters or fewer.`
      : 'A title is required.';
  }

  public cutoffAbsoluteLabel(): string {
    const cutoffDate = typeof this.votingCutoffControl.value === 'string'
      ? this.votingCutoffControl.value : '';
    const cutoffTime = typeof this.votingCutoffTimeControl.value === 'string'
      ? this.votingCutoffTimeControl.value : '';
    if (!cutoffDate.trim()) {
      return '';
    }
    const zone = this.currentMemberZone();
    const cutoff = cutoffDateTimeFor(cutoffDate, cutoffTime, zone);
    return cutoff ? formatVotingCutoffAbsolute(cutoff.toISOString(), zone) : '';
  }

  public cutoffErrorMessage(): string | null {
    const touched = this.votingCutoffControl.touched
      || this.votingCutoffTimeControl.touched
      || this.votingConfigGroup.touched;
    if (!touched) {
      return null;
    }
    if (this.votingConfigGroup.hasError('cutoffRequired')) {
      return 'A voting cutoff is required.';
    }
    if (this.votingConfigGroup.hasError('cutoffNotInFuture')) {
      return 'The voting cutoff must be in the future.';
    }
    return null;
  }

  public optionErrorMessage(index: number): string | null {
    const control = this.responseOptionsArray.at(index);
    if (!control || !control.touched) {
      return null;
    }
    if (control.hasError('required')) {
      return 'A response option is required.';
    }
    if (control.hasError('blank')) {
      return 'Response options cannot be blank.';
    }
    if (control.hasError('maxlength')) {
      return `Each response option must be ${MAX_VOTE_OPTION_LENGTH} characters or fewer.`;
    }
    return null;
  }

  public optionsErrorMessage(): string | null {
    if (!this.responseOptionsArray.touched) {
      return null;
    }
    if (this.responseOptionsArray.hasError('minOptions')
      || this.responseOptionsArray.hasError('maxOptions')) {
      return `Choose between ${MIN_VOTE_OPTIONS} and ${MAX_VOTE_OPTIONS} response options.`;
    }
    if (this.responseOptionsArray.hasError('duplicateOptions')) {
      return 'Response options must be unique ignoring case.';
    }
    return null;
  }

  public showVoteResetWarning(): boolean {
    return this.currentEvent?.status === 'PROPOSED'
      && this.savedVoteCount > 0
      && this.responseOptionsChanged();
  }

  public voteResetWarningMessage(): string | null {
    return this.showVoteResetWarning() ? this.voteResetMessage(this.savedVoteCount) : null;
  }

  public voteResetMessage(count: number): string {
    return `Changing response options will erase all ${count} ${count === 1 ? 'vote' : 'votes'}. `
      + 'Members will have to vote again.';
  }

  public voteResetConfirmText(count: number): string {
    return `Erase ${count} ${count === 1 ? 'vote' : 'votes'} and save`;
  }

  public onAllDayChange(event: Event): void {
    const allDay = (event.target as HTMLInputElement).checked;

    if (allDay) {
      this.startTimeControl.setValue('');
      this.endTimeControl.setValue('');
      this.startTimeControl.disable();
      this.endTimeControl.disable();
    } else {
      this.startTimeControl.enable();
      this.endTimeControl.enable();
    }

    this.form.updateValueAndValidity();
  }

  public addOption(): void {
    this.responseOptionsArray.push(this.createOptionControl(''));
    this.responseOptionsArray.markAsTouched();
    this.updateVotingValidity();
  }

  public removeOption(index: number): void {
    if (index < 0 || index >= this.responseOptionsArray.length) {
      return;
    }
    this.responseOptionsArray.removeAt(index);
    this.responseOptionsArray.markAsTouched();
    this.updateVotingValidity();
  }

  public save(): void {
    this.saveError = null;

    if (this.saving || this.pendingVoteResetCount !== null || this.currentEvent === null) {
      return;
    }

    this.updateVotingValidity();

    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }

    const title = (this.titleControl.value as string).trim();
    if (title.length === 0) {
      this.titleControl.setErrors({blank: true});
      this.titleControl.markAsTouched();
      return;
    }

    const groupName = this.authService.claims()?.groupName;
    if (!groupName || this.groupId === null) {
      this.saveError = 'Could not save the event. Check your connection and try again.';
      return;
    }

    if (this.responseOptionsChanged() && this.savedVoteCount > 0) {
      this.pendingVoteResetCount = this.savedVoteCount;
      return;
    }

    this.submitUpdate(groupName, false);
  }

  public confirmVoteReset(): void {
    if (this.saving || this.currentEvent === null) {
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName || this.groupId === null) {
      return;
    }
    if (this.pendingVoteResetCount === null) {
      return;
    }
    this.pendingVoteResetCount = null;
    this.submitUpdate(groupName, true);
  }

  public dismissVoteReset(): void {
    if (this.saving) {
      return;
    }
    this.pendingVoteResetCount = null;
  }

  private currentMemberZone(): string {
    return this.memberSessionService.currentMember()?.timeZone ?? browserTimeZone();
  }

  private loadEvent(rawEventId: string | null): Observable<EventEditLoadState> {
    const groupName = this.authService.claims()?.groupName;
    const eventId = rawEventId !== null ? Number(rawEventId) : NaN;

    if (!Number.isInteger(eventId) || eventId <= 0) {
      return of({event: null, loading: false, failed: false, notFound: true});
    }
    if (!groupName || this.groupId === null) {
      return of({event: null, loading: false, failed: true, notFound: false});
    }

    return this.eventsService.get(groupName, eventId).pipe(
      map((event: EventSummary) => ({event, loading: false, failed: false, notFound: false})),
      startWith({event: null, loading: true, failed: false, notFound: false}),
      catchError((error: HttpErrorResponse) => of({
        event: null,
        loading: false,
        failed: error.status !== 404,
        notFound: error.status === 404
      }))
    );
  }

  private prefillForm(event: EventSummary): void {
    this.currentEvent = event;
    this.savedResponseOptions = (event.votingConfig?.responseOptions ?? [])
      .map(label => label.trim());
    this.savedCutoffIso = event.votingConfig?.votingCutoff ?? null;
    if (this.savedCutoffIso !== null) {
      const zone = this.currentMemberZone();
      this.baselineCutoffDate = dateValueInZone(this.savedCutoffIso, zone);
      this.baselineCutoffTime = timeValueInZone(this.savedCutoffIso, zone);
    } else {
      this.baselineCutoffDate = null;
      this.baselineCutoffTime = null;
    }
    this.savedVoteCount = event.dates
      .reduce((total, date) => total + (date.votes?.length ?? 0), 0);
    this.pendingVoteResetCount = null;
    this.saveError = null;

    const allDay = event.allDay === true;
    this.form.patchValue({
      title: event.title ?? '',
      description: event.description ?? '',
      location: event.location ?? '',
      allDay,
      startTime: allDay || !event.startTime ? '' : event.startTime.slice(0, 5),
      endTime: allDay || !event.endTime ? '' : event.endTime.slice(0, 5)
    }, {emitEvent: false});

    if (allDay) {
      this.startTimeControl.setValue('', {emitEvent: false});
      this.endTimeControl.setValue('', {emitEvent: false});
      this.startTimeControl.disable({emitEvent: false});
      this.endTimeControl.disable({emitEvent: false});
    } else {
      this.startTimeControl.enable({emitEvent: false});
      this.endTimeControl.enable({emitEvent: false});
    }

    this.responseOptionsArray.clear();
    const optionValues = event.votingConfig?.responseOptions?.length
      ? event.votingConfig.responseOptions
      : ['Yes', 'No'];
    for (const label of optionValues) {
      this.responseOptionsArray.push(this.createOptionControl(label));
    }

    this.votingConfigGroup.patchValue({
      votingCutoff: this.baselineCutoffDate ?? '',
      votingCutoffTime: this.baselineCutoffTime ?? '',
      resolutionMode: event.votingConfig?.resolutionMode ?? 'AUTOMATIC',
      membersCanAddDates: event.votingConfig?.membersCanAddDates ?? true,
      consensusRule: event.votingConfig?.consensusRule ?? 'MOST_VOTES',
      earlyEndEnabled: event.votingConfig?.earlyEndEnabled ?? true,
      tieBreak: event.votingConfig?.tieBreak ?? 'EARLIEST'
    }, {emitEvent: false});

    if (event.status === 'PROPOSED') {
      this.votingConfigGroup.enable({emitEvent: false});
      this.syncEarlyEndDisabled();
    } else {
      this.votingConfigGroup.disable({emitEvent: false});
    }

    this.form.updateValueAndValidity();
    this.form.markAsPristine();
  }

  private cutoffValidator(group: AbstractControl): ValidationErrors | null {
    if (this.currentEvent?.status !== 'PROPOSED') {
      return null;
    }
    const rawDate = group.get('votingCutoff')?.value;
    const dateValue = typeof rawDate === 'string' ? rawDate.trim() : '';
    if (dateValue.length === 0) {
      return {cutoffRequired: true};
    }
    const rawTime = group.get('votingCutoffTime')?.value;
    const timeValue = typeof rawTime === 'string' ? rawTime.trim() : '';
    if (this.isCutoffInputUnchanged(dateValue, timeValue)) {
      return null;
    }
    const cutoff = cutoffDateTimeFor(dateValue, timeValue, this.currentMemberZone());
    if (cutoff === null || Number.isNaN(cutoff.getTime())) {
      return {cutoffNotInFuture: true};
    }
    return cutoff.getTime() > Date.now() ? null : {cutoffNotInFuture: true};
  }

  private isCutoffInputUnchanged(dateValue: string, timeValue: string): boolean {
    return this.baselineCutoffDate !== null
      && this.baselineCutoffTime !== null
      && dateValue.trim() === this.baselineCutoffDate
      && timeValue.trim() === this.baselineCutoffTime;
  }

  private responseOptionsChanged(): boolean {
    if (this.currentEvent?.status !== 'PROPOSED') {
      return false;
    }
    const current = this.responseOptionsArray.controls
      .map(control => typeof control.value === 'string' ? control.value.trim() : '');
    return current.length !== this.savedResponseOptions.length
      || current.some((value, index) => value !== this.savedResponseOptions[index]);
  }

  private submitUpdate(groupName: string, acknowledgeVoteReset: boolean): void {
    if (this.currentEvent === null) {
      return;
    }
    const request = this.buildRequest(acknowledgeVoteReset);
    this.saving = true;
    this.eventsService.update(groupName, this.currentEvent.id, request).subscribe({
      next: () => {
        this.saving = false;
        this.router.navigate(['/page', this.groupId, 'events', this.currentEvent!.id]);
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        const body: unknown = error.error;
        if (error.status === 409 && body !== null && typeof body === 'object') {
          const conflict = body as {code?: unknown; voteCount?: unknown};
          if (conflict.code === 'VOTE_RESET_REQUIRED' && typeof conflict.voteCount === 'number') {
            this.savedVoteCount = conflict.voteCount;
            this.pendingVoteResetCount = conflict.voteCount;
            return;
          }
        }
        this.saveError = this.errorMessage(error, 'Could not save the event. Please try again.');
      }
    });
  }

  private buildRequest(acknowledgeVoteReset: boolean): UpdateEventRequest {
    const event = this.currentEvent!;
    const title = (this.titleControl.value as string).trim();
    const rawDescription = (this.descriptionControl.value as string).trim();
    const description = rawDescription.length > 0 ? rawDescription : null;
    const rawLocation = (this.locationControl.value as string).trim();
    const location = rawLocation.length > 0 ? rawLocation : null;
    const allDay = this.allDayControl.value === true;
    const startTime = allDay ? null : (this.startTimeControl.value as string) || null;
    const endTime = allDay ? null : (this.endTimeControl.value as string) || null;

    const request: UpdateEventRequest = {title, description, location, allDay, startTime, endTime};
    if (event.status === 'PROPOSED') {
      const cutoffDate = (this.votingCutoffControl.value as string) || '';
      const cutoffTime = (this.votingCutoffTimeControl.value as string) || '';
      let votingCutoff: string;
      if (this.isCutoffInputUnchanged(cutoffDate, cutoffTime) && this.savedCutoffIso !== null) {
        votingCutoff = this.savedCutoffIso;
      } else {
        const cutoff = cutoffDateTimeFor(cutoffDate, cutoffTime, this.currentMemberZone());
        votingCutoff = cutoff !== null ? cutoff.toISOString() : '';
      }
      request.votingConfig = {
        votingCutoff,
        responseOptions: this.responseOptionsArray.controls.map(control =>
          typeof control.value === 'string' ? control.value.trim() : ''),
        resolutionMode: this.resolutionModeControl.value as ResolutionMode,
        membersCanAddDates: this.membersCanAddDatesControl.value === true,
        consensusRule: this.consensusRuleControl.value as ConsensusRule,
        earlyEndEnabled: this.earlyEndEnabledControl.value === true,
        tieBreak: this.tieBreakControl.value as TieBreak
      };
    }
    if (acknowledgeVoteReset) {
      request.acknowledgeVoteReset = true;
    }
    return request;
  }

  private errorMessage(error: HttpErrorResponse, fallback: string): string {
    if (error.status < 500 && typeof error.error === 'string' && error.error.trim().length > 0) {
      return error.error.trim();
    }
    if (error.status === 409) {
      return 'That action is not available right now.';
    }
    return fallback;
  }

  private createOptionControl(value: string): FormControl {
    return this.formBuilder.control(value, [
      Validators.required,
      nonBlank(),
      trimmedMaxLength(MAX_VOTE_OPTION_LENGTH)
    ]);
  }

  private syncEarlyEndDisabled(): void {
    if (!this.votingConfigGroup.enabled) {
      return;
    }
    if (this.resolutionModeControl.value === 'MANUAL') {
      this.earlyEndEnabledControl.disable({emitEvent: false});
    } else {
      this.earlyEndEnabledControl.enable({emitEvent: false});
    }
  }

  private updateVotingValidity(): void {
    if (this.currentEvent?.status !== 'PROPOSED') {
      this.form.updateValueAndValidity({emitEvent: false});
      return;
    }
    this.votingCutoffControl.updateValueAndValidity({emitEvent: false});
    this.votingCutoffTimeControl.updateValueAndValidity({emitEvent: false});
    this.votingConfigGroup.updateValueAndValidity({emitEvent: false});
    this.responseOptionsArray.updateValueAndValidity({emitEvent: false});
    this.form.updateValueAndValidity({emitEvent: false});
  }
}
