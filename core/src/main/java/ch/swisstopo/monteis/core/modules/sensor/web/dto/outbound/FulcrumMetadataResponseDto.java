package ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound;

import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.CoordinatesDto;
import java.util.UUID;

public record FulcrumMetadataResponseDto(UUID fulcrumId, String name, CoordinatesDto coordinates) {}
