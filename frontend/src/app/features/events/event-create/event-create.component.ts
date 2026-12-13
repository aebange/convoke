import {Component} from '@angular/core';
import {AbstractControl, FormBuilder, FormControl, FormGroup, ValidationErrors, Validators} from '@angular/forms';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';
import {EventsService} from '../../../services/events.service';
import {EventSummary} from '../../../models/events/event.models';
import {nonBlank} from '../../../utilities/validators';

const TITLE_MAX_LENGTH = 200;
const DESCRIPTION_MAX_LENGTH = 2000;
const LOCATION_MAX_LENGTH = 200;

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

@Component({
  selector: 'app-event-create',
  templateUrl: './event-create.component.html',
  styleUrls: ['./event-create.component.scss']
})
export class EventCreateComponent {

  public readonly form: FormGroup;
  public readonly groupId: number | null;
  public submitting = false;
  public failed = false;

  public constructor(
    private formBuilder: FormBuilder,
    private eventsService: EventsService,
    private authService: AuthService,
    private router: Router
  ) {
    const claims = this.authService.claims();
    this.groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;

    this.form = this.formBuilder.group({
      title: ['', [Validators.required, nonBlank(), Validators.maxLength(TITLE_MAX_LENGTH)]],
      description: ['', [Validators.maxLength(DESCRIPTION_MAX_LENGTH)]],
      location: ['', [Validators.maxLength(LOCATION_MAX_LENGTH)]],
      allDay: [true],
      startTime: [{value: '', disabled: true}],
      endTime: [{value: '', disabled: true}]
    }, {validators: timeShapeValidator});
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

  public get descriptionLength(): number {
    const value = this.descriptionControl.value;
    return typeof value === 'string' ? value.length : 0;
  }

  public titleErrorMessage(): string {
    return this.titleControl.hasError('maxlength')
      ? `The title must be ${TITLE_MAX_LENGTH} characters or fewer.`
      : 'A title is required.';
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

  public submit(): void {
    this.failed = false;

    if (this.submitting) {
      return;
    }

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

    this.submitting = true;
    this.eventsService.create(groupName, {title, description, location, allDay, startTime, endTime}).subscribe({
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
}
