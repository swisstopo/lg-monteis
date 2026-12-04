import {
  CloselyMonitoredParameterResponseDto,
  NotifyingParameterResponseDto,
} from '@core/generated';

export type SensorParameterRow =
  NotifyingParameterResponseDto | CloselyMonitoredParameterResponseDto;
