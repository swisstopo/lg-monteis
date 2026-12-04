package ch.swisstopo.monteis.core.modules.notification.web.dto.outbound;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

public record NotifyingParameterResponseDto(
    @JsonUnwrapped SensorParameterRefDto sensorParameter,
    String unit,
    @Nullable OffsetDateTime latestReadingTimestamp,
    @Nullable Double latestReadingValue,
    @Nullable MeasurementStatus measurementStatus) {}
