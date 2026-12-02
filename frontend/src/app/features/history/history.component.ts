import {ChangeDetectorRef, Component, OnInit} from '@angular/core';
import {AuthService} from '../../services/auth.service';
import {GroupHistoryService} from '../../services/group-history.service';
import {GroupHistoryEntry} from '../../models/history/group-history-entry.model';

@Component({
  selector: 'app-history',
  templateUrl: './history.component.html',
  styleUrls: ['./history.component.scss']
})
export class HistoryComponent implements OnInit {

  public entries: GroupHistoryEntry[] = [];
  public loading: boolean = true;
  public failed: boolean = false;

  public constructor(
    private groupHistoryService: GroupHistoryService,
    private authService: AuthService,
    private changeDetectorRef: ChangeDetectorRef,
  ) {
  }

  public ngOnInit(): void {
    this.loadHistory();
  }

  public loadHistory(): void {
    const groupName = this.authService.claims()?.groupName;

    if (!groupName) {
      this.loading = false;
      this.failed = true;
      this.changeDetectorRef.markForCheck();
      return;
    }

    this.loading = true;
    this.failed = false;

    this.groupHistoryService.getHistory(groupName).subscribe({
      next: (entries: GroupHistoryEntry[]) => {
        this.entries = entries;
        this.loading = false;
        this.changeDetectorRef.markForCheck();
      },
      error: () => {
        this.loading = false;
        this.failed = true;
        this.changeDetectorRef.markForCheck();
      }
    });
  }

  public trackById(_index: number, entry: GroupHistoryEntry): number {
    return entry.id;
  }

  public actionLabel(action: string): string {
    if (action === 'MEMBER_ADDED') {
      return 'Member added';
    }

    const readable = action ? action.replace(/_/g, ' ').trim().toLowerCase() : '';
    return readable ? readable.charAt(0).toUpperCase() + readable.slice(1) : 'Activity';
  }
}
