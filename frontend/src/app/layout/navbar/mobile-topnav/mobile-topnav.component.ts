import {Component, HostListener} from '@angular/core';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';

@Component({
  selector: 'app-mobile-topnav',
  templateUrl: './mobile-topnav.component.html',
  styleUrls: ['./mobile-topnav.component.scss']
})
export class MobileTopnavComponent {

  public menuOpen: boolean = false;

  public constructor(
    private authService: AuthService,
    private router: Router,
  ) {
  }

  public toggleMenu(): void {
    this.menuOpen = !this.menuOpen;
  }

  public logout(): void {
    this.menuOpen = false;
    this.authService.logout();
    this.router.navigate(['']);
  }

  @HostListener('document:click', ['$event'])
  public closeMenuOnOutsideClick(event: MouseEvent): void {
    const target = event.target;
    const clickedInsideMenu = target instanceof Element
      && target.closest('[data-testid="mobile-topnav-menu"]') !== null;

    if (this.menuOpen && !clickedInsideMenu) {
      this.menuOpen = false;
    }
  }

  @HostListener('document:keydown.escape')
  public closeMenuOnEscape(): void {
    this.menuOpen = false;
  }
}
