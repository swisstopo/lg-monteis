package ch.swisstopo.monteis.core.modules.sensor.service;

import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensorNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumService;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorFulcrumMetadata;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class SensorFulcrumMetadataService {

  private final FulcrumService fulcrumService;

  public SensorFulcrumMetadataService(FulcrumService fulcrumService) {
    this.fulcrumService = fulcrumService;
  }

  public SensorFulcrumMetadata getMetadataOf(UUID fulcrumId) {
    return SensorFulcrumMetadataMapper.metadataOf(
        fulcrumService
            .findSensorByFulcrumId(fulcrumId)
            .orElseThrow(() -> new FulcrumSensorNotFoundException(fulcrumId)));
  }
}
