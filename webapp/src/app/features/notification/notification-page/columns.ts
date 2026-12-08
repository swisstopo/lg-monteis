import { DatePipe } from '@angular/common';
import { inject } from '@angular/core';
import { MonitoredParameterResponseDto } from '@core/generated';
import { measurementStateClass } from '@features/measurements/models/measurement-state';
import {
  sensorParameterColumn,
  showMeasurementsColumn,
} from '@features/notification/sensor-parameter-columns/sensor-parameter-columns';
import { getUnitMetadata, Unit } from '@features/sensor/models/sensor.model';
import { TranslateService } from '@ngx-translate/core';
import { timestampComparator } from '@ui/table/comparators';
import { TableColumn } from '@ui/table/table.types';

export function createColumns(datePipe: DatePipe): TableColumn<MonitoredParameterResponseDto>[] {
  const translateService = inject(TranslateService);
  const unitMetadata = getUnitMetadata();
  const header = (key: string) =>
    translateService.translate(`notification.parameters.column.${key}`)();

  const formatLatestReading = (row: MonitoredParameterResponseDto): string => {
    const reading = row.latestReading;
    if (!reading || reading.value == null) return '-';
    const timestamp = datePipe.transform(reading.timestamp, 'medium');
    const value = reading.value.toFixed(2);
    const unit = unitMetadata[row.parameter.unit as Unit]?.symbol() ?? row.parameter.unit ?? '';
    return `${timestamp} ${value} ${unit}`.trim();
  };

  return [
    sensorParameterColumn(header('sensorParameter')),
    {
      colId: 'latestReading',
      headerName: header('latestReading'),
      valueGetter: (params) => params.data?.latestReading?.timestamp,
      valueFormatter: (params) => (params.data ? formatLatestReading(params.data) : '-'),
      cellClass: (params) => measurementStateClass(params.data?.latestReading?.status),
      sortable: true,
      comparator: timestampComparator,
      filter: false,
      floatingFilter: false,
      flex: 2,
    },
    showMeasurementsColumn(header('details'), 'notification.parameters.showMeasurements'),
  ];
}
