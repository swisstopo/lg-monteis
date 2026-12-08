package ch.swisstopo.monteis.core.modules.notification.web.dto.outbound;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.MainExperimentRefDto;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

// field paths match SensorParameterRowResponseDto: same name => same meaning on every sensor page
public record MonitoredParameterResponseDto(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sensorId,
    String name,
    boolean active,
    @Nullable MainExperimentRefDto mainExperiment,
    @Nullable String dasKey,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) MonitoredParameterRefDto parameter,
    @Nullable LatestReadingDto latestReading) {

  public record MonitoredParameterRefDto(
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
      @Nullable String name,
      boolean active,
      Unit unit) {}

  public record LatestReadingDto(
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime timestamp,
      @Nullable Double value,
      @Nullable MeasurementStatus status) {}
}
