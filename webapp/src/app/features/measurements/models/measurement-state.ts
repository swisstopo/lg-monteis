import { MeasurementResponseDto } from '@core/generated';
import { RowClassRules } from 'ag-grid-community';

type MeasurementStatus = MeasurementResponseDto.AlarmStatusEnum;
const { TooLow, TooHigh } = MeasurementResponseDto.AlarmStatusEnum;

export type MeasurementRowState = 'alarm' | 'timeout' | 'exceeds-range' | 'ok';

const isOutside = (status?: MeasurementStatus): boolean => status === TooLow || status === TooHigh;

export const measurementStateClass = (status?: MeasurementStatus): string =>
  isOutside(status) ? 'measurement-state-alarm' : '';

export const isAlarm = (row: MeasurementResponseDto): boolean => isOutside(row.alarmStatus);

const isTimedOut = (row: MeasurementResponseDto): boolean => Boolean(row.timeoutStatus);

export const exceedsRange = (row: MeasurementResponseDto): boolean => isOutside(row.rangeStatus);

export function measurementRowState(row?: MeasurementResponseDto): MeasurementRowState {
  if (!row) return 'ok';
  if (isAlarm(row)) return 'alarm';
  if (isTimedOut(row)) return 'timeout';
  if (exceedsRange(row)) return 'exceeds-range';
  return 'ok';
}

// rules, not getRowClass: ag-grid never removes a getRowClass class when the row data changes
export const measurementRowClassRules: RowClassRules<MeasurementResponseDto> = {
  'measurement-row-alarm': ({ data }) => measurementRowState(data) === 'alarm',
  'measurement-row-timeout': ({ data }) => measurementRowState(data) === 'timeout',
  'measurement-row-exceeds-range': ({ data }) => measurementRowState(data) === 'exceeds-range',
};
