import {Component} from '@angular/core';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService} from '../../../services/member-session.service';

@Component({
  selector: 'app-pc-sidenav',
  templateUrl: './pc-sidenav.component.html',
  styleUrls: ['./pc-sidenav.component.scss']
})
export class PcSidenavComponent {

  public constructor(
    public authService: AuthService,
    private memberSessionService: MemberSessionService,
    private router: Router
  ) {
  }

  public switchIdentity(): void {
    this.memberSessionService.clearActiveMember();
    this.router.navigate(['/page/select-user', this.authService.groupId()]);
  }
}
