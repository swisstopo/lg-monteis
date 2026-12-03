import { MeasurementResponseDto } from '@core/generated';

type MeasurementStatus = MeasurementResponseDto.MeasurementStatusEnum;
const { TooLow, TooHigh } = MeasurementResponseDto.MeasurementStatusEnum;

export type MeasurementRowState = 'alarm' | 'timeout' | 'exceeds-range' | 'ok';

const isOutside = (status?: MeasurementStatus): boolean => status === TooLow || status === TooHigh;

export const measurementStateClass = (status?: MeasurementStatus): string =>
  isOutside(status) ? 'measurement-state-alarm' : '';

export const isAlarm = (row: MeasurementResponseDto): boolean =>
  isOutside(row.measurementStatus) || isOutside(row.specialAlarmStatus);

const isOverdue = (row: MeasurementResponseDto): boolean => {
  if (row.timeout == null || !row.newestMeasurement) return false;
  return Date.now() - Date.parse(row.newestMeasurement) > row.timeout * 1000;
};

export const isTimedOut = (row: MeasurementResponseDto): boolean =>
  isOverdue(row) && Boolean(row.notificationActive || row.closelyMonitored);

export const exceedsRange = (row: MeasurementResponseDto): boolean => isOutside(row.rangeStatus);

export function measurementRowState(row?: MeasurementResponseDto): MeasurementRowState {
  if (!row) return 'ok';
  if (isAlarm(row)) return 'alarm';
  if (isTimedOut(row)) return 'timeout';
  if (exceedsRange(row)) return 'exceeds-range';
  return 'ok';
}

export function measurementRowClass(row?: MeasurementResponseDto): string | undefined {
  const state = measurementRowState(row);
  return state === 'ok' ? undefined : `measurement-row-${state}`;
}
