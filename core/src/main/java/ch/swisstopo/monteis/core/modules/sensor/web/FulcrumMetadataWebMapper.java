package ch.swisstopo.monteis.core.modules.sensor.web;

import ch.swisstopo.monteis.core.modules.sensor.domain.FulcrumMetadata;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.FulcrumMetadataResponseDto;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface FulcrumMetadataWebMapper {

  FulcrumMetadataResponseDto toDto(FulcrumMetadata metadata);
}
