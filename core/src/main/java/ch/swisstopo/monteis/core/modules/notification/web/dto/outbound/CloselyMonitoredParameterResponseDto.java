package ch.swisstopo.monteis.core.modules.notification.web.dto.outbound;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record CloselyMonitoredParameterResponseDto(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sensorParameterId,
    String sensorName,
    @Nullable String sensorParameterName,
    @Nullable String dasKey,
    @Nullable OffsetDateTime latestReadingTimestamp,
    boolean sensorActive,
    boolean sensorParameterActive,
    @Nullable String mainExperimentName) {}
