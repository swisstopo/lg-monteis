package ch.swisstopo.monteis.core.infrastructure.fulcrum;

import java.util.UUID;

public class FulcrumSensorNotFoundException extends RuntimeException {

  public static final String MESSAGE_KEY = "fulcrum.sensor.not-found";

  public FulcrumSensorNotFoundException(UUID fulcrumId) {
    super("Fulcrum holds no sensor record with Fulcrum ID " + fulcrumId);
  }
}
