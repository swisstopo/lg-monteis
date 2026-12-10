package ch.swisstopo.monteis.core.modules.sensor.web.dto.nested;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

public record MainExperimentRefDto(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name) {}
