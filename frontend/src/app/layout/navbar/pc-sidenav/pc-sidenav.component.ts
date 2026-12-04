import {Component} from '@angular/core';
import {Router} from '@angular/router';
import {AuthService} from '../../../services/auth.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {RuntimeEnvironmentService} from '../../../services/runtime-environment.service';

@Component({
  selector: 'app-pc-sidenav',
  templateUrl: './pc-sidenav.component.html',
  styleUrls: ['./pc-sidenav.component.scss']
})
export class PcSidenavComponent {

  public readonly showSwitchIdentity: boolean;

  public constructor(
    public authService: AuthService,
    private memberSessionService: MemberSessionService,
    private runtimeEnvironmentService: RuntimeEnvironmentService,
    private router: Router
  ) {
    this.showSwitchIdentity = this.runtimeEnvironmentService.isDevelopmentServer();
  }

  public switchIdentity(): void {
    this.memberSessionService.clearActiveMember();
    this.router.navigate(['/page/select-user', this.authService.groupId()]);
  }
}
