package ch.swisstopo.monteis.core.modules.notification.web.dto.outbound;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

public record CloselyMonitoredParameterResponseDto(
    @JsonUnwrapped SensorParameterRefDto sensorParameter,
    @Nullable OffsetDateTime latestReadingTimestamp,
    @Nullable String mainExperimentName) {}
