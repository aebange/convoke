import {Component} from '@angular/core';
import {AbstractControl, FormArray, FormBuilder, FormControl, FormGroup, ValidationErrors, ValidatorFn, Validators} from '@angular/forms';
import {Router} from '@angular/router';
import {combineLatest, Observable, of} from 'rxjs';
import {catchError, debounceTime, distinctUntilChanged, map, startWith, switchMap} from 'rxjs/operators';
import {AuthService} from '../../../services/auth.service';
import {AvailabilityService} from '../../../services/availability.service';
import {EventsService} from '../../../services/events.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {AvailabilitySummary} from '../../../models/availability/availability.models';
import {
  ConsensusRule,
  CreateEventRequest,
  EventSummary,
  ResolutionMode,
  TieBreak
} from '../../../models/events/event.models';
import {
  cutoffDateTimeFor,
  formatEventDate,
  formatVotingCutoffAbsolute
} from '../../../utilities/event-time';
import {browserTimeZone} from '../../../utilities/timezones';
import {
  candidateDateError,
  MAX_CANDIDATE_DATES,
  MAX_DATE_DAYS_AHEAD,
  maxDateValue,
  todayDateValue
} from '../../../utilities/event-dates';
import {nonBlank} from '../../../utilities/validators';

const TITLE_MAX_LENGTH = 200;
const DESCRIPTION_MAX_LENGTH = 2000;
const LOCATION_MAX_LENGTH = 200;
const MIN_VOTE_OPTIONS = 2;
const MAX_VOTE_OPTIONS = 6;
const MAX_VOTE_OPTION_LENGTH = 40;
const AVAILABILITY_DEBOUNCE_MS = 300;

interface CreateAvailabilityState {
  dates: string[];
  summary: AvailabilitySummary | null;
  loading: boolean;
  failed: boolean;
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

function votingCutoffValidator(zone: () => string): ValidatorFn {
  return (group: AbstractControl): ValidationErrors | null => {
    const rawDate = group.get('votingCutoff')?.value;
    const dateValue = typeof rawDate === 'string' ? rawDate : '';
    if (dateValue.trim().length === 0) {
      return null;
    }
    const rawTime = group.get('votingCutoffTime')?.value;
    const timeValue = typeof rawTime === 'string' ? rawTime : '';
    const cutoff = cutoffDateTimeFor(dateValue, timeValue, zone());
    if (cutoff === null || Number.isNaN(cutoff.getTime())) {
      return {cutoffNotInFuture: true};
    }
    return cutoff.getTime() > Date.now() ? null : {cutoffNotInFuture: true};
  };
}

function candidateDateValidator(control: AbstractControl): ValidationErrors | null {
  const value = typeof control.value === 'string' ? control.value : '';
  switch (candidateDateError(value)) {
    case 'invalid':
      return {invalidDate: true};
    case 'inPast':
      return {dateInPast: true};
    case 'tooFar':
      return {dateTooFar: true};
    default:
      return null;
  }
}

function candidateDatesValidator(array: AbstractControl): ValidationErrors | null {
  const values = (array as FormArray).controls
    .map(control => typeof control.value === 'string' ? control.value.trim() : '')
    .filter((value: string) => value.length > 0);
  const errors: ValidationErrors = {};

  if (values.length > MAX_CANDIDATE_DATES) {
    errors['maxDates'] = true;
  }
  if (new Set(values).size !== values.length) {
    errors['duplicateDates'] = true;
  }

  return Object.keys(errors).length > 0 ? errors : null;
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
  selector: 'app-event-create',
  templateUrl: './event-create.component.html',
  styleUrls: ['./event-create.component.scss']
})
export class EventCreateComponent {

  public readonly form: FormGroup;
  public readonly groupId: number | null;
  public readonly availabilityState$: Observable<CreateAvailabilityState>;
  public readonly memberZone$: Observable<string>;
  public submitting = false;
  public failed = false;

  public constructor(
    private formBuilder: FormBuilder,
    private eventsService: EventsService,
    private availabilityService: AvailabilityService,
    private authService: AuthService,
    private router: Router,
    private memberSessionService: MemberSessionService
  ) {
    const claims = this.authService.claims();
    this.groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;
    this.memberZone$ = this.memberSessionService.activeMember$.pipe(
      map(member => member?.timeZone ?? browserTimeZone()),
      distinctUntilChanged()
    );

    this.form = this.formBuilder.group({
      title: ['', [Validators.required, nonBlank(), Validators.maxLength(TITLE_MAX_LENGTH)]],
      description: ['', [Validators.maxLength(DESCRIPTION_MAX_LENGTH)]],
      location: ['', [Validators.maxLength(LOCATION_MAX_LENGTH)]],
      dates: this.formBuilder.array([this.createDateControl()], candidateDatesValidator),
      defaultDate: [''],
      allDay: [true],
      startTime: [{value: '', disabled: true}],
      endTime: [{value: '', disabled: true}],
      votingConfig: this.formBuilder.group({
        votingCutoff: ['', [Validators.required]],
        votingCutoffTime: [''],
        responseOptions: this.formBuilder.array(
          [this.createOptionControl('Yes'), this.createOptionControl('No')],
          responseOptionsValidator
        ),
        resolutionMode: ['AUTOMATIC'],
        membersCanAddDates: [true],
        consensusRule: ['MOST_VOTES'],
        earlyEndEnabled: [true],
        tieBreak: ['EARLIEST']
      }, {validators: votingCutoffValidator(() => this.currentMemberZone())})
    }, {validators: timeShapeValidator});

    this.votingConfigGroup.disable();
    this.resolutionModeControl.valueChanges.subscribe(() => this.syncEarlyEndDisabled());

    const candidateDates$ = this.datesArray.valueChanges.pipe(
      startWith(this.datesArray.value),
      map(() => this.availabilityDates()),
      distinctUntilChanged((previous, current) => previous.join('|') === current.join('|')),
      debounceTime(AVAILABILITY_DEBOUNCE_MS)
    );
    this.availabilityState$ = combineLatest([candidateDates$, this.memberZone$]).pipe(
      switchMap(([dates, viewerZone]: [string[], string]) =>
        this.requestAvailability(dates, viewerZone))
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

  public get datesArray(): FormArray {
    return this.form.get('dates') as FormArray;
  }

  public get defaultDateControl(): FormControl {
    return this.form.get('defaultDate') as FormControl;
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
    return todayDateValue();
  }

  public get maxDate(): string {
    return maxDateValue();
  }

  public get descriptionLength(): number {
    const value = this.descriptionControl.value;
    return typeof value === 'string' ? value.length : 0;
  }

  public selectedDates(): string[] {
    return this.datesArray.controls
      .map(control => typeof control.value === 'string' ? control.value.trim() : '')
      .filter((value: string) => value.length > 0);
  }

  public hasSelectedDates(): boolean {
    return this.selectedDates().length > 0;
  }

  public hasExactlyOneDate(): boolean {
    return this.selectedDates().length === 1;
  }

  public hasVotingDates(): boolean {
    return this.selectedDates().length >= 2;
  }

  public defaultDateOptions(): string[] {
    return Array.from(new Set(this.selectedDates())).sort();
  }

  public dateLabel(date: string): string {
    return formatEventDate(date);
  }

  public trackByDate(_index: number, date: string): string {
    return date;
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
    if (this.votingCutoffControl.hasError('required')) {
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

  public dateErrorMessage(index: number): string | null {
    const control = this.datesArray.at(index);
    if (!control || !control.touched) {
      return null;
    }
    if (control.hasError('invalidDate')) {
      return 'Enter a valid date.';
    }
    if (control.hasError('dateInPast')) {
      return 'Candidate dates must be today or later.';
    }
    if (control.hasError('dateTooFar')) {
      return `Candidate dates must be within ${MAX_DATE_DAYS_AHEAD} days.`;
    }
    return null;
  }

  public datesErrorMessage(): string | null {
    const touched = this.datesArray.touched
      || this.datesArray.controls.some(control => control.touched);
    if (!touched) {
      return null;
    }
    if (this.datesArray.hasError('duplicateDates')) {
      return 'Candidate dates must be unique.';
    }
    if (this.datesArray.hasError('maxDates')) {
      return `An event may have at most ${MAX_CANDIDATE_DATES} candidate dates.`;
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

  public addDate(): void {
    this.datesArray.push(this.createDateControl());
    this.datesArray.markAsTouched();
    this.onDatesChanged();
  }

  public removeDate(index: number): void {
    if (index < 0 || index >= this.datesArray.length) {
      return;
    }
    this.datesArray.removeAt(index);
    this.datesArray.markAsTouched();
    this.onDatesChanged();
  }

  public onDateChange(index: number, event: Event): void {
    const control = this.datesArray.at(index);
    if (!control) {
      return;
    }
    const value = (event.target as HTMLInputElement).value;
    if (control.value !== value) {
      control.setValue(value);
    }
    this.onDatesChanged();
  }

  public onDatesChanged(): void {
    const dates = this.selectedDates();

    if (dates.length === 0) {
      this.allDayControl.setValue(true, {emitEvent: false});
      this.startTimeControl.setValue('', {emitEvent: false});
      this.endTimeControl.setValue('', {emitEvent: false});
      this.startTimeControl.disable();
      this.endTimeControl.disable();
    } else if (this.allDayControl.value === true) {
      this.startTimeControl.disable();
      this.endTimeControl.disable();
    } else {
      this.startTimeControl.enable();
      this.endTimeControl.enable();
    }

    if (dates.length >= 2) {
      this.votingConfigGroup.enable();
      this.syncEarlyEndDisabled();
      const options = this.defaultDateOptions();
      const currentDefault = this.defaultDateControl.value as string;
      if (!currentDefault || !options.includes(currentDefault)) {
        this.defaultDateControl.setValue(options[0] ?? '', {emitEvent: false});
      }
    } else {
      this.votingConfigGroup.disable();
      this.defaultDateControl.setValue('', {emitEvent: false});
    }

    this.form.updateValueAndValidity({emitEvent: false});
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

  public submit(): void {
    this.failed = false;

    if (this.submitting) {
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
      this.failed = true;
      return;
    }

    const rawDescription = (this.descriptionControl.value as string).trim();
    const description = rawDescription.length > 0 ? rawDescription : null;

    const rawLocation = (this.locationControl.value as string).trim();
    const location = rawLocation.length > 0 ? rawLocation : null;

    const allDay = this.allDayControl.value === true;
    const startTime = allDay ? null : (this.startTimeControl.value as string) || null;
    const endTime = allDay ? null : (this.endTimeControl.value as string) || null;
    const dates = this.selectedDates();

    const request: CreateEventRequest = {title, description, location, allDay, startTime, endTime};
    if (dates.length > 0) {
      request.dates = dates;
    }
    if (dates.length >= 2) {
      const cutoffDate = (this.votingCutoffControl.value as string) || '';
      const cutoffTime = (this.votingCutoffTimeControl.value as string) || '';
      const cutoff = cutoffDateTimeFor(cutoffDate, cutoffTime, this.currentMemberZone());
      if (cutoff === null) {
        this.votingConfigGroup.updateValueAndValidity();
        this.form.markAllAsTouched();
        return;
      }
      request.defaultDate = (this.defaultDateControl.value as string)
        || this.defaultDateOptions()[0]
        || null;
      request.votingConfig = {
        votingCutoff: cutoff.toISOString(),
        responseOptions: this.responseOptionsArray.controls.map(control =>
          typeof control.value === 'string' ? control.value.trim() : ''),
        resolutionMode: this.resolutionModeControl.value as ResolutionMode,
        membersCanAddDates: this.membersCanAddDatesControl.value === true,
        consensusRule: this.consensusRuleControl.value as ConsensusRule,
        earlyEndEnabled: this.earlyEndEnabledControl.value === true,
        tieBreak: this.tieBreakControl.value as TieBreak
      };
    }

    this.submitting = true;
    this.eventsService.create(groupName, request).subscribe({
      next: (created: EventSummary) => {
        this.submitting = false;
        this.router.navigate(['/page', this.groupId, 'events', created.id]);
      },
      error: () => {
        this.submitting = false;
        this.failed = true;
      }
    });
  }

  private currentMemberZone(): string {
    return this.memberSessionService.currentMember()?.timeZone ?? browserTimeZone();
  }

  private availabilityDates(): string[] {
    return Array.from(new Set(
      this.selectedDates().filter(date => candidateDateError(date) === null)
    ));
  }

  private requestAvailability(dates: string[], viewerZone: string): Observable<CreateAvailabilityState> {
    if (dates.length === 0) {
      return of({dates: [], summary: null, loading: false, failed: false});
    }

    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return of({dates, summary: null, loading: false, failed: true});
    }

    const sorted = dates.slice().sort();
    const from = sorted[0];
    const to = sorted[sorted.length - 1];

    return this.availabilityService.summary(groupName, from, to, viewerZone).pipe(
      map((summary: AvailabilitySummary) => ({dates, summary, loading: false, failed: false})),
      startWith({dates, summary: null, loading: true, failed: false}),
      catchError(() => of({dates, summary: null, loading: false, failed: true}))
    );
  }

  private createDateControl(value = ''): FormControl {
    return this.formBuilder.control(value, [candidateDateValidator]);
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
    if (!this.hasVotingDates()) {
      return;
    }
    this.votingCutoffControl.updateValueAndValidity({emitEvent: false});
    this.votingCutoffTimeControl.updateValueAndValidity({emitEvent: false});
    this.votingConfigGroup.updateValueAndValidity({emitEvent: false});
    this.responseOptionsArray.updateValueAndValidity({emitEvent: false});
    this.form.updateValueAndValidity({emitEvent: false});
  }
}
