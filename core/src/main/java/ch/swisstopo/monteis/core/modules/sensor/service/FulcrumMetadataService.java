package ch.swisstopo.monteis.core.modules.sensor.service;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensorNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumService;
import ch.swisstopo.monteis.core.modules.sensor.domain.FulcrumMetadata;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.CoordinatesIncomplete;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.NameInvalid;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.NotASensor;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataResult.Usable;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class FulcrumMetadataService {

  private final FulcrumService fulcrumService;

  public FulcrumMetadataService(FulcrumService fulcrumService) {
    this.fulcrumService = fulcrumService;
  }

  public FulcrumMetadata findOrFail(UUID fulcrumId) {
    FulcrumMetadataResult result =
        fulcrumService
            .findSensorByFulcrumId(fulcrumId)
            .map(FulcrumMetadataMapper::metadataOf)
            .orElseThrow(() -> new FulcrumSensorNotFoundException(fulcrumId));
    return switch (result) {
      case Usable(FulcrumMetadata metadata) -> metadata;
      // system, packer or interval: not in the sensor collection from MONTEIS's side
      case NotASensor _ -> throw new FulcrumSensorNotFoundException(fulcrumId);
      case CoordinatesIncomplete(var missingAxes) ->
          throw new ObjectBusinessValidationException(
              "sensor.fulcrum.coordinatesMissing",
              Map.of("fulcrumId", fulcrumId.toString(), "missing", String.join(", ", missingAxes)));
      case NameInvalid _ ->
          throw new ObjectBusinessValidationException(
              "sensor.fulcrum.nameInvalid", Map.of("fulcrumId", fulcrumId.toString()));
    };
  }
}
