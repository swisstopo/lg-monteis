package ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.nested.ChartPointDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.AlarmLimitsDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.CoordinatesDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.RangeLimitsDto;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record MeasurementResponseDto(
    UUID sensorParameterId,
    String dasKey,
    String experimentName,
    String experimentAbbreviation,
    String sensorName,
    String sensorParameterName,
    OffsetDateTime newestMeasurement,
    Double measureValue,
    String unit,
    String sensorType,
    CoordinatesDto coordinates,
    AlarmLimitsDto alarmLimits,
    Boolean notificationActive,
    Integer notificationTriggerCount,
    Integer timeout,
    Boolean closelyMonitored,
    AlarmLimitsDto specialAlarmLimits,
    RangeLimitsDto rangeLimits,
    Boolean active,
    String comment,
    List<ChartPointDto> trend,
    // the latest reading against the alarm limits
    MeasurementStatus alarmStatus,
    // the latest reading against the special alarm limits
    MeasurementStatus specialAlarmStatus,
    // the latest reading against the sensor range
    MeasurementStatus rangeStatus,
    // the newest reading is older than the timeout
    Boolean timeoutStatus) {}
