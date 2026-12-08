import { inject } from '@angular/core';
import { MonitoredParameterResponseDto } from '@core/generated';
import {
  dasKeyFilterModel,
  measurementsTableLink,
} from '@features/measurements/measurements-table-link';
import { WorkbenchRouter } from '@scion/workbench';
import { caseInsensitiveComparator } from '@ui/table/comparators';
import { rowActionsColumn } from '@ui/table/row-actions-cell-renderer/row-actions-cell-renderer';
import { TableColumn } from '@ui/table/table.types';
import { SensorParameterCellRenderer } from './sensor-parameter-cell-renderer';

export function sensorParameterLabel(row: MonitoredParameterResponseDto): string {
  return row.parameter.name ? `${row.name} – ${row.parameter.name}` : (row.dasKey ?? '');
}

export function sensorParameterColumn<T extends MonitoredParameterResponseDto>(
  headerName: string,
): TableColumn<T> {
  return {
    colId: 'sensorParameter',
    headerName,
    valueGetter: (params) => (params.data ? sensorParameterLabel(params.data) : ''),
    cellRenderer: SensorParameterCellRenderer,
    sortable: true,
    sort: 'asc',
    comparator: caseInsensitiveComparator,
    filter: false,
    floatingFilter: false,
    flex: 2,
  };
}

export function showMeasurementsColumn<T extends MonitoredParameterResponseDto>(
  headerName: string,
  labelKey: string,
): TableColumn<T> {
  const workbenchRouter = inject(WorkbenchRouter);
  return {
    ...rowActionsColumn<T>([
      {
        labelKey,
        icon: 'open_in_new',
        disabled: (row) => !row.dasKey,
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
