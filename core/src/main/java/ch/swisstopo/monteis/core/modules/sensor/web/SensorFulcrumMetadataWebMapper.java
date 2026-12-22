package ch.swisstopo.monteis.core.modules.sensor.web;

import ch.swisstopo.monteis.core.modules.sensor.domain.SensorFulcrumMetadata;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.SensorFulcrumMetadataResponseDto;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface SensorFulcrumMetadataWebMapper {

  SensorFulcrumMetadataResponseDto toDto(SensorFulcrumMetadata metadata);
}
