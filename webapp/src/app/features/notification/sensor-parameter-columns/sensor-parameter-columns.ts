import { inject } from '@angular/core';
import {
  CloselyMonitoredParameterResponseDto,
  NotifyingParameterResponseDto,
} from '@core/generated';
import {
  dasKeyFilterModel,
  measurementsTableLink,
} from '@features/measurements/measurements-table-link';
import { WorkbenchRouter } from '@scion/workbench';
import { rowActionsColumn } from '@ui/table/row-actions-cell-renderer/row-actions-cell-renderer';
import { TableColumn } from '@ui/table/table.types';
import { SensorParameterCellRenderer } from './sensor-parameter-cell-renderer';

export type SensorParameterRow =
  NotifyingParameterResponseDto | CloselyMonitoredParameterResponseDto;

export function sensorParameterLabel(parameter: SensorParameterRow): string {
  return parameter.sensorParameterName
    ? `${parameter.sensorName} – ${parameter.sensorParameterName}`
    : (parameter.dasKey ?? '');
}

export function sensorParameterColumn<T extends SensorParameterRow>(
  headerName: string,
): TableColumn<T> {
  return {
    colId: 'sensorParameter',
    headerName,
    valueGetter: (params) => (params.data ? sensorParameterLabel(params.data) : ''),
    cellRenderer: SensorParameterCellRenderer,
    sortable: true,
    sort: 'asc',
    comparator: (a: string, b: string) => a.localeCompare(b, undefined, { sensitivity: 'base' }),
    filter: false,
    floatingFilter: false,
    flex: 2,
  };
}

export function showMeasurementsColumn<T extends SensorParameterRow>(
  headerName: string,
  labelKey: string,
): TableColumn<T> {
  const workbenchRouter = inject(WorkbenchRouter);
  return {
    ...rowActionsColumn<T>([
      {
        labelKey,
        icon: 'open_in_new',
        disabled: (parameter) => !parameter.dasKey,
        // blank, not auto: auto would re-filter every open measurement table tab
        run: ({ dasKey }) => {
          if (!dasKey) return;
          void workbenchRouter.navigate(measurementsTableLink(dasKeyFilterModel(dasKey)), {
            target: 'blank',
          });
        },
      },
    ]),
    headerName,
    width: 96,
  };
}
