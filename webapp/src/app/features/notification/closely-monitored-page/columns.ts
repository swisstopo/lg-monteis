import { DatePipe } from '@angular/common';
import { inject } from '@angular/core';
import { CloselyMonitoredParameterResponseDto } from '@core/generated';
import {
  sensorParameterColumn,
  showMeasurementsColumn,
} from '@features/notification/sensor-parameter-columns/sensor-parameter-columns';
import { TranslateService } from '@ngx-translate/core';
import { caseInsensitiveComparator, timestampComparator } from '@ui/table/comparators';
import { TableColumn } from '@ui/table/table.types';

export function createColumns(
  datePipe: DatePipe,
): TableColumn<CloselyMonitoredParameterResponseDto>[] {
  const translateService = inject(TranslateService);
  const header = (key: string) =>
    translateService.translate(`notification.closelyMonitored.column.${key}`)();

  return [
    sensorParameterColumn(header('sensorName')),
    {
      colId: 'mainExperiment',
      headerName: header('experiment'),
      valueGetter: (params) => params.data?.mainExperimentName ?? '',
      valueFormatter: (params) => params.value || '-',
      sortable: true,
      comparator: caseInsensitiveComparator,
      filter: false,
      floatingFilter: false,
      flex: 1,
    },
    {
      colId: 'latestReading',
      headerName: header('latestReading'),
      valueGetter: (params) => params.data?.latestReadingTimestamp,
      valueFormatter: (params) =>
        params.value ? (datePipe.transform(params.value as string, 'medium') ?? '-') : '-',
      sortable: true,
      comparator: timestampComparator,
      filter: false,
      floatingFilter: false,
      flex: 1,
    },
    showMeasurementsColumn(header('details'), 'notification.closelyMonitored.openDetails'),
  ];
}
