import {Component, Input} from '@angular/core';

@Component({
  selector: 'app-info-tooltip',
  templateUrl: './info-tooltip.component.html',
  styleUrls: ['./info-tooltip.component.scss']
})
export class InfoTooltipComponent {
  private static nextId = 0;

  @Input() public text = '';
  @Input() public fieldName = '';
  @Input() public testId: string | null = null;

  public readonly tooltipId = `info-tooltip-${InfoTooltipComponent.nextId++}`;
  public open = false;
  private pinned = false;

  public onMouseEnter(): void {
    this.open = true;
  }

  public onMouseLeave(): void {
    if (!this.pinned) {
      this.open = false;
    }
  }

  public onFocus(): void {
    this.open = true;
  }

  public onBlur(): void {
    this.pinned = false;
    this.open = false;
  }

  public onClick(event: Event): void {
    event.preventDefault();
    event.stopPropagation();
    this.pinned = !this.pinned;
    this.open = this.pinned;
  }

  public close(): void {
    this.pinned = false;
    this.open = false;
  }
}
