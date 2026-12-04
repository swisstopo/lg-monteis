import { DatePipe } from '@angular/common';
import { inject } from '@angular/core';
import { NotifyingParameterResponseDto } from '@core/generated';
import { measurementStateClass } from '@features/measurements/models/measurement-state';
import {
  sensorParameterColumn,
  showMeasurementsColumn,
} from '@features/notification/sensor-parameter-columns/sensor-parameter-columns';
import { getUnitMetadata, Unit } from '@features/sensor/models/sensor.model';
import { TranslateService } from '@ngx-translate/core';
import { timestampComparator } from '@ui/table/comparators';
import { TableColumn } from '@ui/table/table.types';

export function createColumns(datePipe: DatePipe): TableColumn<NotifyingParameterResponseDto>[] {
  const translateService = inject(TranslateService);
  const unitMetadata = getUnitMetadata();
  const header = (key: string) =>
    translateService.translate(`notification.parameters.column.${key}`)();

  const formatLatestReading = (parameter: NotifyingParameterResponseDto): string => {
    if (!parameter.latestReadingTimestamp || parameter.latestReadingValue == null) return '-';
    const timestamp = datePipe.transform(parameter.latestReadingTimestamp, 'medium');
    const value = parameter.latestReadingValue.toFixed(2);
    const unit = unitMetadata[parameter.unit as Unit]?.symbol() ?? parameter.unit ?? '';
    return `${timestamp} ${value} ${unit}`.trim();
  };

  return [
    sensorParameterColumn(header('sensorParameter')),
    {
      colId: 'latestReading',
      headerName: header('latestReading'),
      valueGetter: (params) => params.data?.latestReadingTimestamp,
      valueFormatter: (params) => (params.data ? formatLatestReading(params.data) : '-'),
      cellClass: (params) => measurementStateClass(params.data?.measurementStatus),
      sortable: true,
      comparator: timestampComparator,
      filter: false,
      floatingFilter: false,
      flex: 2,
    },
    showMeasurementsColumn(header('details'), 'notification.parameters.showMeasurements'),
  ];
}
