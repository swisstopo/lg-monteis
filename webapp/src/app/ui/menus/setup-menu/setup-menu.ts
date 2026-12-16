import { Component } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { RouteButton } from '@ui/buttons/route-button/route-button';

@Component({
  selector: 'app-sensor-menu',
  imports: [RouteButton, TranslatePipe],
  templateUrl: './setup-menu.html',
})
export default class SetupMenu {}
