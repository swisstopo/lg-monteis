package ch.swisstopo.monteis.core.modules.notification.web.dto.outbound;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record SensorParameterRefDto(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sensorParameterId,
    String sensorName,
    @Nullable String sensorParameterName,
    @Nullable String dasKey,
    boolean sensorActive,
    boolean sensorParameterActive) {}
