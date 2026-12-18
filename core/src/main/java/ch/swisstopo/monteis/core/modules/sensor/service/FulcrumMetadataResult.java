package ch.swisstopo.monteis.core.modules.sensor.service;

import ch.swisstopo.monteis.core.modules.sensor.domain.FulcrumMetadata;
import java.util.List;

sealed interface FulcrumMetadataResult {

  record Usable(FulcrumMetadata metadata) implements FulcrumMetadataResult {}

  record NotASensor() implements FulcrumMetadataResult {}

  record CoordinatesIncomplete(List<String> missingAxes) implements FulcrumMetadataResult {}

  record NameInvalid() implements FulcrumMetadataResult {}
}
