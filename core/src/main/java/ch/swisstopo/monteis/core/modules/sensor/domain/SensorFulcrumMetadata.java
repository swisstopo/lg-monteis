package ch.swisstopo.monteis.core.modules.sensor.domain;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import java.util.Map;
import java.util.UUID;

public record SensorFulcrumMetadata(UUID fulcrumId, String name, Coordinates coordinates) {
  public SensorFulcrumMetadata {
    // a cut or blank name would pass unnoticed, the admin fixes the title in Fulcrum instead
    if (name == null
        || name.isBlank()
        || name.length() < Sensor.NAME_MIN_LENGTH
        || name.length() > Sensor.NAME_MAX_LENGTH) {
      throw new ObjectBusinessValidationException(
          "sensor.fulcrum.nameInvalid", Map.of("fulcrumId", String.valueOf(fulcrumId)));
    }
  }
}
