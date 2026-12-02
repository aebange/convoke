import {ComponentFixture, TestBed} from '@angular/core/testing';
import {ReactiveFormsModule} from '@angular/forms';
import {MatDialogRef} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatInputModule} from '@angular/material/input';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {By} from '@angular/platform-browser';
import {CreateGroupDialogComponent} from './create-group-dialog.component';

describe('CreateGroupDialogComponent', () => {
  let fixture: ComponentFixture<CreateGroupDialogComponent>;
  let component: CreateGroupDialogComponent;
  let dialogRef: jasmine.SpyObj<MatDialogRef<CreateGroupDialogComponent>>;

  beforeEach(() => {
    dialogRef = jasmine.createSpyObj<MatDialogRef<CreateGroupDialogComponent>>('MatDialogRef', ['close']);

    TestBed.configureTestingModule({
      declarations: [CreateGroupDialogComponent],
      imports: [
        ReactiveFormsModule,
        MatFormFieldModule,
        MatInputModule,
        NoopAnimationsModule
      ],
      providers: [
        {provide: MatDialogRef, useValue: dialogRef}
      ]
    });

    fixture = TestBed.createComponent(CreateGroupDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  function fillValidForm(): void {
    component.groupForm.get('groupName')?.setValue('MIKES-FRIENDS');
    component.groupForm.get('groupPassword')?.setValue('password1');
    component.groupForm.get('adminPassphrase')?.setValue('adminpass1');
    component.memberNames.at(0).setValue('Mike');
    fixture.detectChanges();
  }

  function submitButton(): HTMLButtonElement {
    return fixture.debugElement
      .query(By.css('[data-testid="create-group-submit"]'))
      .nativeElement as HTMLButtonElement;
  }

  it('is invalid with the submit button disabled until every field is filled', () => {
    expect(component.groupForm.valid).toBeFalse();
    expect(submitButton().disabled).toBeTrue();

    component.groupForm.get('groupName')?.setValue('MIKES-FRIENDS');
    component.groupForm.get('groupPassword')?.setValue('password1');
    component.groupForm.get('adminPassphrase')?.setValue('adminpass1');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeFalse();
    expect(submitButton().disabled).toBeTrue();

    component.memberNames.at(0).setValue('Mike');
    fixture.detectChanges();

    expect(component.groupForm.valid).toBeTrue();
    expect(submitButton().disabled).toBeFalse();
  });

  it('is invalid when the admin passphrase equals the group password', () => {
    fillValidForm();

    component.groupForm.get('adminPassphrase')?.setValue('password1');
    fixture.detectChanges();

    expect(component.groupForm.hasError('passphraseMatchesPassword')).toBeTrue();
    expect(component.groupForm.valid).toBeFalse();
    expect(fixture.nativeElement.textContent)
      .toContain('Admin passphrase must be different from the group password');
  });

  it('is invalid when member names differ only by case and whitespace', () => {
    fillValidForm();

    component.memberNames.at(0).setValue('Ana');
    component.addMember();
    component.memberNames.at(1).setValue(' ana ');
    fixture.detectChanges();

    expect(component.groupForm.hasError('duplicateMemberNames')).toBeTrue();
    expect(component.groupForm.valid).toBeFalse();
  });

  it('adds member rows and never removes the last one', () => {
    expect(component.memberNames.length).toBe(1);

    component.addMember();
    expect(component.memberNames.length).toBe(2);

    component.removeMember(0);
    expect(component.memberNames.length).toBe(1);

    component.removeMember(0);
    expect(component.memberNames.length).toBe(1);
  });

  it('enables the submit button when every field is valid', () => {
    fillValidForm();

    expect(component.groupForm.valid).toBeTrue();
    expect(submitButton().disabled).toBeFalse();
  });

  it('closes the dialog when Cancel is clicked', () => {
    const cancel = fixture.debugElement.query(By.css('[data-testid="create-group-cancel"]'));

    cancel.triggerEventHandler('click', null);

    expect(dialogRef.close).toHaveBeenCalled();
  });
});
