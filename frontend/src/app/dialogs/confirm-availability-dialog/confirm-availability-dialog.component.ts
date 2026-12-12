import {Component, Inject} from '@angular/core';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';

export interface ConfirmAvailabilityDialogData {
  actingName: string;
  targetName: string;
}

@Component({
  selector: 'app-confirm-availability-dialog',
  templateUrl: './confirm-availability-dialog.component.html',
  styleUrls: ['./confirm-availability-dialog.component.scss']
})
export class ConfirmAvailabilityDialogComponent {

  public constructor(
    private dialogRef: MatDialogRef<ConfirmAvailabilityDialogComponent, boolean>,
    @Inject(MAT_DIALOG_DATA) public data: ConfirmAvailabilityDialogData
  ) {
  }

  public cancel(): void {
    this.dialogRef.close(false);
  }

  public confirm(): void {
    this.dialogRef.close(true);
  }
}
