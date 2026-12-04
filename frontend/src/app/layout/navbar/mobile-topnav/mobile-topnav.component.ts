import {Component, ElementRef, HostListener, ViewChild} from '@angular/core';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {RuntimeEnvironmentService} from '../../../services/runtime-environment.service';

@Component({
  selector: 'app-mobile-topnav',
  templateUrl: './mobile-topnav.component.html',
  styleUrls: ['./mobile-topnav.component.scss']
})
export class MobileTopnavComponent {

  @ViewChild('menuTrigger')
  private menuTrigger?: ElementRef<HTMLButtonElement>;

  @ViewChild('menuContainer')
  private menuContainer?: ElementRef<HTMLElement>;

  public isMenuOpen = false;

  public readonly showSwitchIdentity: boolean;

  public constructor(
    private authService: AuthService,
    private memberSessionService: MemberSessionService,
    private runtimeEnvironmentService: RuntimeEnvironmentService,
    private router: Router
  ) {
    this.showSwitchIdentity = this.runtimeEnvironmentService.isDevelopmentServer();
  }

  public toggleMenu(): void {
    this.isMenuOpen = !this.isMenuOpen;
  }

  public closeMenu(): void {
    this.isMenuOpen = false;
  }

  public openAdmin(): void {
    this.closeMenu();
    this.router.navigate(['/page', this.authService.groupId(), 'admin']);
  }

  public switchIdentity(): void {
    this.closeMenu();
    this.memberSessionService.clearActiveMember();
    this.router.navigate(['/page/select-user', this.authService.groupId()]);
  }

  public logout(): void {
    this.closeMenu();
    this.authService.logout();
    this.router.navigate(['']);
  }

  @HostListener('document:keydown.escape')
  public onEscape(): void {
    if (!this.isMenuOpen) {
      return;
    }

    const focusWasInsideMenu = this.menuContainer?.nativeElement.contains(document.activeElement) ?? false;
    this.closeMenu();

    if (focusWasInsideMenu) {
      this.menuTrigger?.nativeElement.focus();
    }
  }

  @HostListener('document:click', ['$event'])
  public onDocumentClick(event: MouseEvent): void {
    if (!this.isMenuOpen) {
      return;
    }

    const target = event.target;
    if (target instanceof Node && !this.menuContainer?.nativeElement.contains(target)) {
      this.closeMenu();
    }
  }
}
