package ch.swisstopo.monteis.core.modules.sensor.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.modules.sensor.service.FulcrumMetadataService;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.FulcrumMetadataResponseDto;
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
public class FulcrumMetadataController {

  private final FulcrumMetadataService fulcrumMetadataService;
  private final FulcrumMetadataWebMapper mapper;

  public FulcrumMetadataController(
      FulcrumMetadataService fulcrumMetadataService, FulcrumMetadataWebMapper mapper) {
    this.fulcrumMetadataService = fulcrumMetadataService;
    this.mapper = mapper;
  }

  @Operation(
      summary = "Look up the Fulcrum metadata of a sensor",
      description =
          "Reads the record with this Fulcrum ID from Fulcrum and returns the Fulcrum metadata a"
              + " sensor takes from it: the name (the record's title) and the coordinates (LV95)."
              + " 404 fulcrum.sensor.not-found when Fulcrum has no record with this ID or the"
              + " record is a system, packer or interval rather than a sensor. 422"
              + " sensor.fulcrum.coordinatesMissing (with the missing axes) or"
              + " sensor.fulcrum.nameInvalid (title empty or not 2 to 50 characters) when the"
              + " record cannot serve as Fulcrum metadata. Admins only.")
  @ApiResponse(responseCode = "200", description = "Fulcrum metadata found")
  @GetMapping(path = ApiPaths.FULCRUM_SENSOR, produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<FulcrumMetadataResponseDto> getFulcrumMetadata(
      @PathVariable UUID fulcrumId) {
    return ResponseEntity.ok(mapper.toDto(fulcrumMetadataService.findOrFail(fulcrumId)));
  }
}
