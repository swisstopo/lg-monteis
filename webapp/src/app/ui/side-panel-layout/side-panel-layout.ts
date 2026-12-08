import { ChangeDetectionStrategy, Component, input } from '@angular/core';

@Component({
  selector: 'app-side-panel-layout',
  templateUrl: './side-panel-layout.html',
  styleUrl: './side-panel-layout.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SidePanelLayout {
  readonly heading = input.required<string>();
}
