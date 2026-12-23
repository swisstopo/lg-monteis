package ch.swisstopo.monteis.core.modules.sensor.service;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensor;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensorNotFoundException;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorFulcrumMetadata;
import java.util.List;
import java.util.Map;

final class SensorFulcrumMetadataMapper {

  private SensorFulcrumMetadataMapper() {}

  static SensorFulcrumMetadata metadataOf(FulcrumSensor fulcrumSensor) {
    // system, packer or interval: not in the sensor collection from MONTEIS's side
    if (!fulcrumSensor.isSensor()) {
      throw new FulcrumSensorNotFoundException(fulcrumSensor.fulcrumId());
    }
    List<String> missingAxes = fulcrumSensor.missingCoordinateAxes();
    if (!missingAxes.isEmpty()) {
      throw new ObjectBusinessValidationException(
          "sensor.fulcrum.coordinatesMissing",
          Map.of(
              "fulcrumId",
              fulcrumSensor.fulcrumId().toString(),
              "missing",
              String.join(", ", missingAxes)));
    }
    return new SensorFulcrumMetadata(
        fulcrumSensor.fulcrumId(),
        fulcrumSensor.title(),
        new Coordinates(
            fulcrumSensor.xPointWithOffset(),
            fulcrumSensor.yPointWithOffset(),
            fulcrumSensor.zPointWithOffset()));
  }
}
