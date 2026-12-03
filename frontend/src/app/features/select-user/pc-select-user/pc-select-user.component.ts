import {Component, EventEmitter, Input, Output} from '@angular/core';
import {GroupMember} from '../../../models/groups/group.models';
import {SelectionStep} from '../../../models/select-user-page/selection.model';

@Component({
  selector: 'app-pc-select-user',
  templateUrl: './pc-select-user.component.html',
  styleUrls: ['./pc-select-user.component.scss']
})
export class PcSelectUserComponent {

  @Input() public step: SelectionStep = 'roster';
  @Input() public members: GroupMember[] = [];
  @Input() public selectedMember: GroupMember | null = null;
  @Input() public loading: boolean = false;
  @Input() public failed: boolean = false;
  @Input() public submitting: boolean = false;
  @Input() public commitError: string | null = null;

  @Output() public memberSelected = new EventEmitter<GroupMember>();
  @Output() public back = new EventEmitter<void>();
  @Output() public retry = new EventEmitter<void>();
  @Output() public addRequested = new EventEmitter<void>();
  @Output() public continueRequested = new EventEmitter<void>();

  public selectMember(member: GroupMember): void {
    this.memberSelected.emit(member);
  }

  public openAddMember(): void {
    this.addRequested.emit();
  }

  public continueSession(): void {
    this.continueRequested.emit();
  }
}
