import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ParameterAlarmRowResponseDto } from '@core/generated';
import { TranslatePipe } from '@ngx-translate/core';
import { ICellRendererAngularComp } from 'ag-grid-angular';
import { ICellRendererParams } from 'ag-grid-community';

@Component({
  selector: 'app-sensor-parameter-cell-renderer',
  imports: [TranslatePipe],
  template: `
    <span>{{ label() }}</span>
    @if (inactive()) {
      <span class="inactive-tag" data-testid="inactive">{{
        'notification.parameters.inactive' | translate
      }}</span>
    }
  `,
  styles: `
    .inactive-tag {
      margin-left: 0.5rem;
      padding: 0 0.4rem;
      border-radius: 0.25rem;
      border: 1px solid currentColor;
      font: var(--mat-sys-body-small);
      opacity: 0.7;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SensorParameterCellRenderer implements ICellRendererAngularComp {
  protected readonly label = signal('');
  protected readonly inactive = signal(false);

  agInit(params: ICellRendererParams<ParameterAlarmRowResponseDto, string>): void {
    this.refresh(params);
  }

  refresh(params: ICellRendererParams<ParameterAlarmRowResponseDto, string>): boolean {
    this.label.set(params.value ?? '');
    this.inactive.set(params.data?.active === false || params.data?.parameter.active === false);
    return true;
  }
}
