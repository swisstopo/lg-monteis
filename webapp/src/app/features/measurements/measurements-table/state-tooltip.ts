import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { MeasurementResponseDto } from '@core/generated';
import {
  measurementRowState,
  MeasurementRowState,
} from '@features/measurements/models/measurement-state';
import { ITooltipAngularComp } from 'ag-grid-angular';
import { ITooltipParams } from 'ag-grid-community';

/**
 * Tooltip for a colored measurement row: a rectangular box in the row's state color with the
 * state text (the tooltip value) in white.
 */
@Component({
  selector: 'app-state-tooltip',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '<div class="state-tooltip" [class]="state()">{{ text() }}</div>',
  styles: `
    .state-tooltip {
      padding: 8px 16px;
      font-size: 14px;
      color: white;
    }

    .alarm {
      background-color: var(--app-measurement-alarm-color);
    }

    .timeout {
      background-color: var(--app-measurement-timeout-color);
    }

    .exceeds-range {
      background-color: var(--app-measurement-exceeds-range-color);
    }
  `,
})
export class StateTooltip implements ITooltipAngularComp {
  protected readonly state = signal<MeasurementRowState>('ok');
  protected readonly text = signal('');

  agInit(params: ITooltipParams<MeasurementResponseDto, unknown>): void {
    this.state.set(measurementRowState(params.data));
    this.text.set(String(params.value ?? ''));
  }
}
