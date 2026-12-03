package ch.swisstopo.monteis.core.modules.notification.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredParameterService;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.CloselyMonitoredParameterResponseDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CloselyMonitoredParameterController {

  private final CloselyMonitoredParameterService service;

  public CloselyMonitoredParameterController(CloselyMonitoredParameterService service) {
    this.service = service;
  }

  @Operation(
      summary = "Get the closely monitored parameters",
      description =
          "Every sensor parameter that is Closely monitored, across all experiments, with its"
              + " sensor's main experiment and the time of its newest measurement, sorted by sensor"
              + " name, then parameter name. Not paged. Monteis-Admins only.")
  @ApiResponse(
      responseCode = "200",
      description = "Successfully retrieved closely monitored parameters")
  @ApiResponse(responseCode = "403", description = "The caller is not a Monteis-Admin")
  @GetMapping(
      path = ApiPaths.CLOSELY_MONITORED_PARAMETERS,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public List<CloselyMonitoredParameterResponseDto> findCloselyMonitoredParameters() {
    return service.findCloselyMonitoredParameters();
  }
}
