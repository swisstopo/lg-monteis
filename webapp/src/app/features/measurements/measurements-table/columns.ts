import { DatePipe } from '@angular/common';
import { inject } from '@angular/core';
import {
  ExperimentControllerService,
  MeasurementResponseDto,
  SensorParameterResponseDto,
} from '@core/generated';
import { getUnitMetadata, secondsToHours, Unit } from '@features/sensor/models/sensor.model';
import { TranslateService } from '@ngx-translate/core';
import { MultiSelectFilter } from '@ui/filters/multi-select-filter/multi-select-filter';
import { TableColumn } from '@ui/table/table.types';
import { ColDefField } from 'ag-grid-community';
import { firstValueFrom } from 'rxjs';
import { TrendCellRenderer } from './trend-cell-renderer';

type Column = TableColumn<MeasurementResponseDto>;

export function createColumns(datePipe: DatePipe): Column[] {
  const translateService = inject(TranslateService);
  const experimentApi = inject(ExperimentControllerService);
  const unitMetadata = getUnitMetadata();

  const translate = (key: string) => translateService.translate(key)();
  const yes = translate('sensor.active.column.yes');
  const no = translate('sensor.active.column.no');

  const column = (
    field: ColDefField<MeasurementResponseDto>,
    headerKey: string,
    overrides: Column = {},
  ): Column => ({ field, headerName: translate(headerKey), sortable: true, ...overrides });

  const text: Column = { filter: 'agTextColumnFilter' };
  const number: Column = { filter: 'agNumberColumnFilter' };
  const boolean: Column = {
    filter: MultiSelectFilter,
    filterParams: {
      valuesProvider: () =>
        Promise.resolve([
          { displayName: yes, value: 'true' },
          { displayName: no, value: 'false' },
        ]),
    },
    cellDataType: false,
    valueFormatter: (params) => (params.value ? yes : no),
  };

  return [
    column('experimentName', 'measurements-table.column.experimentName', {
      filter: MultiSelectFilter,
      filterParams: {
        valuesProvider: async () => {
          const experiments = await firstValueFrom(experimentApi.getAllExperiments());
          return experiments
            .map((experiment) => experiment.name)
            .filter((name): name is string => !!name)
            .map((name) => ({ displayName: name, value: name }));
        },
        blankOptionLabel: translate('sensor.mainExperiment.none'),
      },
    }),
    column('experimentAbbreviation', 'experiment.abbreviation.label', text),
    column('dasKey', 'measurements-table.column.dasKey', text),
    column('sensorName', 'measurements-table.column.sensorName', text),
    column('sensorParameterName', 'measurements-table.column.sensorParameterName', text),
    column('sensorType', 'measurements-table.column.sensorType', text),
    column('newestMeasurement', 'measurements-table.column.newestMeasurement', {
      filter: 'agDateColumnFilter',
      valueFormatter: (params) =>
        params.value ? (datePipe.transform(params.value, 'medium') ?? '') : '-',
    }),
    column('measureValue', 'measurements-table.column.measureValue', {
      ...number,
      valueFormatter: (params) => (params.value != null ? Number(params.value).toFixed(2) : '-'),
    }),
    column('unit', 'measurements-table.column.unit', {
      filter: MultiSelectFilter,
      filterParams: {
        valuesProvider: () =>
          Promise.resolve(
            Object.values(SensorParameterResponseDto.UnitEnum).map((value) => ({
              value,
              displayName: unitMetadata[value as Unit]?.symbol() ?? value,
            })),
          ),
      },
      valueFormatter: (params) => unitMetadata[params.value as Unit]?.symbol() ?? params.value,
    }),
    column('trend', 'measurements-table.column.trend', {
      sortable: false,
      filter: false,
      cellRenderer: TrendCellRenderer,
    }),
    column('alarmLimits.lower', 'sensor.alarmLimit.low.label', number),
    column('alarmLimits.upper', 'sensor.alarmLimit.high.label', number),
    column('notificationActive', 'sensor.parameter.notificationActive.label', boolean),
    column('notificationTriggerCount', 'sensor.parameter.notificationTriggerCount.label', number),
    column('timeout', 'sensor.parameter.timeout.label', {
      filter: false,
      valueFormatter: (params) => (params.value == null ? '' : `${secondsToHours(params.value)} h`),
    }),
    column('closelyMonitored', 'sensor.parameter.closelyMonitored.label', boolean),
    column('specialAlarmLimits.lower', 'sensor.specialAlarmLimit.low.label', number),
    column('specialAlarmLimits.upper', 'sensor.specialAlarmLimit.high.label', number),
    column('rangeLimits.lower', 'sensor.rangeLimit.low.label', number),
    column('rangeLimits.upper', 'sensor.rangeLimit.high.label', number),
    column('active', 'measurements-table.column.active', boolean),
    column('coordinates.x', 'sensor.coordinate.xLocal.label', number),
    column('coordinates.y', 'sensor.coordinate.yLocal.label', number),
    column('coordinates.z', 'sensor.coordinate.zLocal.label', number),
    column('comment', 'measurements-table.column.comment', {
      ...text,
      tooltip: (params) => params.value,
      width: 400,
      suppressAutoSize: true,
    }),
  ];
}
