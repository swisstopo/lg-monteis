package ch.swisstopo.monteis.core.modules.sensor.service;

import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.FulcrumMetadata;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.CoordinatesIncomplete;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.NameInvalid;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.NotASensor;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.Usable;
import java.util.List;

final class FulcrumMetadataMapper {

  private FulcrumMetadataMapper() {}

  static FulcrumMetadataResult metadataOf(FulcrumSensor fulcrumSensor) {
    if (!fulcrumSensor.isSensor()) {
      return new NotASensor();
    }
    List<String> missingAxes = fulcrumSensor.missingCoordinateAxes();
    if (!missingAxes.isEmpty()) {
      return new CoordinatesIncomplete(missingAxes);
    }
    // a cut or blank name would pass unnoticed, the admin fixes the title in Fulcrum instead
    if (!Sensor.isValidName(fulcrumSensor.title())) {
      return new NameInvalid();
    }
    return new Usable(
        new FulcrumMetadata(
            fulcrumSensor.fulcrumId(),
            fulcrumSensor.title(),
            new Coordinates(
                fulcrumSensor.xPointWithOffset(),
                fulcrumSensor.yPointWithOffset(),
                fulcrumSensor.zPointWithOffset())));
  }
}
