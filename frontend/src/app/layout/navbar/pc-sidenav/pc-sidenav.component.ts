import {Component} from '@angular/core';
import {AuthService} from '../../../services/auth.service';

@Component({
  selector: 'app-pc-sidenav',
  templateUrl: './pc-sidenav.component.html',
  styleUrls: ['./pc-sidenav.component.scss']
})
export class PcSidenavComponent {

  public constructor(public authService: AuthService) {
  }
}
