package ch.swisstopo.monteis.core.modules.notification.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredRecipientService;
import ch.swisstopo.monteis.core.modules.notification.web.dto.inbound.RecipientIdsDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.RecipientCandidateDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CloselyMonitoredRecipientController {

  private final CloselyMonitoredRecipientService service;
  private final RecipientWebMapper mapper;

  public CloselyMonitoredRecipientController(
      CloselyMonitoredRecipientService service, RecipientWebMapper mapper) {
    this.service = service;
    this.mapper = mapper;
  }

  @Operation(
      summary = "Get the Closely monitored recipients",
      description =
          "Every candidate (the enabled members of the Keycloak group '/Monteis Admin', with their"
              + " contact details, sorted by name), each marked whether it gets the alarms of the"
              + " Closely monitored sensor parameters. One global list: nobody is selected until"
              + " someone saves it. Stored users who lost the Monteis-Admin role are no candidates"
              + " and left out. Monteis-Admins only.")
  @ApiResponse(responseCode = "200", description = "Successfully retrieved recipients")
  @ApiResponse(responseCode = "403", description = "The caller is no Monteis-Admin")
  @ApiResponse(
      responseCode = "502",
      description = "Keycloak refused to show users, its permissions for MONTEIS are misconfigured")
  @ApiResponse(responseCode = "503", description = "Keycloak is unavailable")
  @GetMapping(
      path = ApiPaths.CLOSELY_MONITORED_RECIPIENTS,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public List<RecipientCandidateDto> findCloselyMonitoredRecipients() {
    return mapper.toDtos(service.recipients());
  }

  @Operation(
      summary = "Replace the Closely monitored recipients",
      description =
          "Stores the whole list as sent and answers like the GET. An empty list is valid and"
              + " means nobody gets the alarms of the Closely monitored sensor parameters. Stored"
              + " users who lost the Monteis-Admin role are hidden: left out of the answer, but"
              + " kept stored, so they get the alarms again once the role is back. Their ids are"
              + " no candidates, sending one gives a 422.")
  @ApiResponse(responseCode = "200", description = "Successfully replaced recipients")
  @ApiResponse(responseCode = "400", description = "The body is no JSON object or holds no UUIDs")
  @ApiResponse(responseCode = "403", description = "The caller is no Monteis-Admin")
  @ApiResponse(
      responseCode = "422",
      description = "The list or one of its ids is missing, or an id is no Monteis-Admin")
  @ApiResponse(
      responseCode = "502",
      description =
          "Keycloak refused to show users, its permissions for MONTEIS are misconfigured, nothing"
              + " was stored")
  @ApiResponse(responseCode = "503", description = "Keycloak is unavailable, nothing was stored")
  @PutMapping(
      path = ApiPaths.CLOSELY_MONITORED_RECIPIENTS,
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public List<RecipientCandidateDto> replaceCloselyMonitoredRecipients(
      @Valid @RequestBody RecipientIdsDto dto) {
    return mapper.toDtos(service.replace(Set.copyOf(dto.userIds())));
  }
}
