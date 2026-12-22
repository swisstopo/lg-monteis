package ch.swisstopo.monteis.core.modules.sensor.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorFulcrumMetadataService;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.SensorFulcrumMetadataResponseDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

// own controller: the resource is a record in Fulcrum, not a MONTEIS sensor
@RestController
public class SensorFulcrumMetadataController {

  private final SensorFulcrumMetadataService sensorFulcrumMetadataService;
  private final SensorFulcrumMetadataWebMapper mapper;

  public SensorFulcrumMetadataController(
      SensorFulcrumMetadataService sensorFulcrumMetadataService,
      SensorFulcrumMetadataWebMapper mapper) {
    this.sensorFulcrumMetadataService = sensorFulcrumMetadataService;
    this.mapper = mapper;
  }

  @Operation(
      summary = "Look up the Sensor Fulcrum metadata",
      description =
          "Reads the record with this Fulcrum ID from Fulcrum and returns the Sensor Fulcrum"
              + " metadata a sensor takes from it: the name (the record's title) and the"
              + " coordinates (LV95). 404 fulcrum.sensor.not-found when Fulcrum has no record with"
              + " this ID or the record is a system, packer or interval rather than a sensor. 422"
              + " sensor.fulcrum.coordinatesMissing (with the missing axes) or"
              + " sensor.fulcrum.nameInvalid (title empty or not 2 to 50 characters) when the"
              + " record cannot serve as Sensor Fulcrum metadata. Admins only.")
  @ApiResponse(responseCode = "200", description = "Sensor Fulcrum metadata found")
  @GetMapping(path = ApiPaths.FULCRUM_SENSOR, produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<SensorFulcrumMetadataResponseDto> getSensorFulcrumMetadata(
      @PathVariable UUID fulcrumId) {
    return ResponseEntity.ok(mapper.toDto(sensorFulcrumMetadataService.getMetadataOf(fulcrumId)));
  }
}
