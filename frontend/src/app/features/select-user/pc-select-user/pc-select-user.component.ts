import {Component, EventEmitter, Input, Output} from '@angular/core';
import {GroupMember} from '../../../models/groups/group.models';

@Component({
  selector: 'app-pc-select-user',
  templateUrl: './pc-select-user.component.html',
  styleUrls: ['./pc-select-user.component.scss']
})
export class PcSelectUserComponent {

  @Input() public members: GroupMember[] = [];
  @Input() public selectedMember: GroupMember | null = null;
  @Input() public loading: boolean = false;
  @Input() public failed: boolean = false;

  @Output() public memberSelected = new EventEmitter<GroupMember>();
  @Output() public back = new EventEmitter<void>();
  @Output() public retry = new EventEmitter<void>();
  @Output() public addRequested = new EventEmitter<void>();

  public selectMember(member: GroupMember): void {
    this.memberSelected.emit(member);
  }

  public openAddMember(): void {
    this.addRequested.emit();
  }

  public openUserSession(): void {
  }
}
