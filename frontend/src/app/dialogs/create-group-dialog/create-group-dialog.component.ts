import {Component, OnInit} from '@angular/core';
import {FormArray, FormBuilder, FormControl, FormGroup, Validators} from '@angular/forms';
import {MatDialogRef} from '@angular/material/dialog';
import {
  maxBytes,
  nonBlank,
  passphraseDiffersFrom,
  passwordContainsLetter,
  passwordContainsNumber,
  passwordMinLength,
  uniqueMemberNames
} from '../../utilities/validators';

const GROUP_NAME_PATTERN = /^[a-zA-Z0-9_-]+$/;
const SECRET_MAX_BYTES = 72;
const MEMBER_MAX_COUNT = 50;

@Component({
  selector: 'app-create-group-dialog',
  templateUrl: './create-group-dialog.component.html',
  styleUrls: ['./create-group-dialog.component.scss']
})
export class CreateGroupDialogComponent implements OnInit {

  public groupForm: FormGroup;

  public constructor(
    private formBuilder: FormBuilder,
    private dialogRef: MatDialogRef<CreateGroupDialogComponent>,
  ) {
  }

  public ngOnInit() {
    this.groupForm = this.formBuilder.group({
      groupName: [null, [
        Validators.required,
        Validators.maxLength(50),
        Validators.pattern(GROUP_NAME_PATTERN)
      ]],
      groupPassword: [null, [
        Validators.required,
        passwordMinLength(8),
        passwordContainsLetter(),
        passwordContainsNumber(),
        maxBytes(SECRET_MAX_BYTES)
      ]],
      adminPassphrase: [null, [
        Validators.required,
        passwordMinLength(8),
        passwordContainsLetter(),
        passwordContainsNumber(),
        maxBytes(SECRET_MAX_BYTES)
      ]],
      memberNames: this.formBuilder.array([this.createMemberControl()])
    }, {
      validators: [
        passphraseDiffersFrom('groupPassword'),
        uniqueMemberNames('memberNames')
      ]
    });
  }

  public get memberNames(): FormArray {
    return this.groupForm.get('memberNames') as FormArray;
  }

  public addMember(): void {
    if (this.memberNames.length >= MEMBER_MAX_COUNT) {
      return;
    }

    this.memberNames.push(this.createMemberControl());
  }

  public removeMember(index: number): void {
    if (this.memberNames.length <= 1) {
      return;
    }

    this.memberNames.removeAt(index);
  }

  public closeDialogClicked(): void {
    this.dialogRef.close();
  }

  public continueClicked(): void {
    this.dialogRef.close();
  }

  private createMemberControl(): FormControl {
    return this.formBuilder.control(null, [
      Validators.required,
      nonBlank(),
      Validators.maxLength(50)
    ]);
  }

}
