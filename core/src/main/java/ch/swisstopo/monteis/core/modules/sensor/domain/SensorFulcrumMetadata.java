package ch.swisstopo.monteis.core.modules.sensor.domain;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import java.util.Map;
import java.util.UUID;

public record SensorFulcrumMetadata(UUID fulcrumId, String name, Coordinates coordinates) {
  public static final int NAME_MIN_LENGTH = 2;
  public static final int NAME_MAX_LENGTH = 50;

  public SensorFulcrumMetadata {
    // a cut or blank name would pass unnoticed, the admin fixes the title in Fulcrum instead
    if (name == null
        || name.isBlank()
        || name.length() < NAME_MIN_LENGTH
        || name.length() > NAME_MAX_LENGTH) {
      throw new ObjectBusinessValidationException(
          "sensor.fulcrum.nameInvalid", Map.of("fulcrumId", fulcrumId.toString()));
    }
  }
}
