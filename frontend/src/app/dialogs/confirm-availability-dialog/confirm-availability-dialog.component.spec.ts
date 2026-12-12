import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {
  ConfirmAvailabilityDialogComponent,
  ConfirmAvailabilityDialogData
} from './confirm-availability-dialog.component';

describe('ConfirmAvailabilityDialogComponent', () => {
  let fixture: ComponentFixture<ConfirmAvailabilityDialogComponent>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ConfirmAvailabilityDialogComponent, boolean>>;
  const data: ConfirmAvailabilityDialogData = {actingName: 'Alice', targetName: 'Bob'};

  beforeEach(() => {
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);

    TestBed.configureTestingModule({
      declarations: [ConfirmAvailabilityDialogComponent],
      providers: [
        {provide: MatDialogRef, useValue: dialogRef},
        {provide: MAT_DIALOG_DATA, useValue: data}
      ]
    });

    fixture = TestBed.createComponent(ConfirmAvailabilityDialogComponent);
    fixture.detectChanges();
  });

  it('names the acting member and the member being edited', () => {
    const text = fixture.nativeElement.querySelector(
      '[data-testid="confirm-availability-text"]') as HTMLElement;

    expect(text.textContent).toContain('Alice');
    expect(text.textContent).toContain('Bob');
  });

  it('closes with true when confirmed', () => {
    (fixture.nativeElement.querySelector(
      '[data-testid="confirm-availability-confirm"]') as HTMLButtonElement).click();

    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('closes with false when cancelled', () => {
    (fixture.nativeElement.querySelector(
      '[data-testid="confirm-availability-cancel"]') as HTMLButtonElement).click();

    expect(dialogRef.close).toHaveBeenCalledWith(false);
  });
});
