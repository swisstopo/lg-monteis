package ch.swisstopo.monteis.core.modules.notification.web.dto.outbound;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.MainExperimentRefDto;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

// field paths match SensorParameterRowResponseDto: same name => same meaning on every sensor page
public record ParameterAlarmRowResponseDto(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sensorId,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active,
    @Nullable MainExperimentRefDto mainExperiment,
    @Nullable String dasKey,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ParameterAlarmRowParameterDto parameter,
    @Nullable ParameterAlarmRowLatestReadingDto latestReading) {

  public record ParameterAlarmRowParameterDto(
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
      @Nullable String name,
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active,
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Unit unit) {}

  public record ParameterAlarmRowLatestReadingDto(
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime timestamp,
      @Nullable Double value,
      @Nullable MeasurementStatus status) {}
}
