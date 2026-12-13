import {Component} from '@angular/core';
import {FormBuilder, FormControl, FormGroup, Validators} from '@angular/forms';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';
import {EventsService} from '../../../services/events.service';
import {EventSummary} from '../../../models/events/event.models';
import {nonBlank} from '../../../utilities/validators';

const TITLE_MAX_LENGTH = 200;
const DESCRIPTION_MAX_LENGTH = 2000;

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
      description: ['', [Validators.maxLength(DESCRIPTION_MAX_LENGTH)]]
    });
  }

  public get titleControl(): FormControl {
    return this.form.get('title') as FormControl;
  }

  public get descriptionControl(): FormControl {
    return this.form.get('description') as FormControl;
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

    this.submitting = true;
    this.eventsService.create(groupName, {title, description}).subscribe({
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
