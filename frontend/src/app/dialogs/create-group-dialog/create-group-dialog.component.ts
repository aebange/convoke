import {Component, OnInit} from '@angular/core';
import {FormArray, FormBuilder, FormControl, FormGroup, Validators} from '@angular/forms';
import {HttpErrorResponse} from '@angular/common/http';
import {Router} from '@angular/router';
import {MatDialogRef} from '@angular/material/dialog';
import {AuthService} from '../../services/auth.service';
import {GroupService} from '../../services/group.service';
import {GroupDetail} from '../../models/groups/group.models';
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
  public submitting = false;
  public createError: string | null = null;
  public createdGroup: GroupDetail | null = null;

  public constructor(
    private formBuilder: FormBuilder,
    private dialogRef: MatDialogRef<CreateGroupDialogComponent>,
    private groupService: GroupService,
    private authService: AuthService,
    private router: Router,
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
    if (this.groupForm.invalid || this.submitting || this.createdGroup !== null) {
      return;
    }

    this.submitting = true;
    this.createError = null;

    const name = this.trimmedValue('groupName');
    const password = this.groupForm.get('groupPassword')?.value;
    const adminPassphrase = this.groupForm.get('adminPassphrase')?.value;
    const memberNames = this.memberNames.controls
      .map(control => typeof control.value === 'string' ? control.value.trim() : '')
      .filter(memberName => memberName.length > 0);

    this.groupService.createGroup({name, password, adminPassphrase, memberNames}).subscribe({
      next: (created: GroupDetail) => {
        this.createdGroup = created;

        this.authService.login(created.name, password).subscribe({
          next: (response) => {
            this.submitting = false;
            this.dialogRef.close();
            this.router.navigate(['page/select-user', response.groupId]);
          },
          error: () => {
            this.submitting = false;
            this.createError = 'Your group was created, but we couldn\'t sign you in. '
              + 'Use \'Enter Group Name\' with your group name and password.';
          }
        });
      },
      error: (error: HttpErrorResponse) => {
        this.submitting = false;
        this.createError = (error.status === 400 || error.status === 409)
          && typeof error.error === 'string'
          && error.error.trim().length > 0
          ? error.error
          : 'Something went wrong. Please try again.';
      }
    });
  }

  private trimmedValue(controlName: string): string {
    const value = this.groupForm.get(controlName)?.value;
    return typeof value === 'string' ? value.trim() : '';
  }

  private createMemberControl(): FormControl {
    return this.formBuilder.control(null, [
      Validators.required,
      nonBlank(),
      Validators.maxLength(50)
    ]);
  }

}
