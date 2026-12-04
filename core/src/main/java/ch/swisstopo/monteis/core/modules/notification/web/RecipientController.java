package ch.swisstopo.monteis.core.modules.notification.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredRecipientService;
import ch.swisstopo.monteis.core.modules.notification.service.RecipientService;
import ch.swisstopo.monteis.core.modules.notification.web.dto.inbound.RecipientIdsDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.RecipientCandidateDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.RecipientsResponseDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RecipientController {

  private final RecipientService service;
  private final CloselyMonitoredRecipientService closelyMonitoredService;
  private final RecipientWebMapper mapper;

  public RecipientController(
      RecipientService service,
      CloselyMonitoredRecipientService closelyMonitoredService,
      RecipientWebMapper mapper) {
    this.service = service;
    this.closelyMonitoredService = closelyMonitoredService;
    this.mapper = mapper;
  }

  @Operation(
      summary = "Get the Recipients of an experiment",
      description =
          "Every Recipient candidate (the enabled members of the experiment's read and read +"
              + " write groups, with their contact details, sorted by name), each marked whether"
              + " it gets the alarms. The PIs are selected until the list is saved for the first"
              + " time, the saved list after that. Saved users who lost access to the experiment"
              + " are no candidates and left out. Monteis-Admins are no candidates. Needs write"
              + " access: only PIs and Monteis-Admins see the notification page.")
  @ApiResponse(responseCode = "200", description = "Successfully retrieved recipients")
  @ApiResponse(responseCode = "403", description = "The caller may not read the experiment")
  @ApiResponse(responseCode = "404", description = "The experiment does not exist")
  @ApiResponse(
      responseCode = "502",
      description = "Keycloak refused to show users, its permissions for MONTEIS are misconfigured")
  @ApiResponse(responseCode = "503", description = "Keycloak is unavailable")
  @GetMapping(path = ApiPaths.EXPERIMENT_RECIPIENTS, produces = MediaType.APPLICATION_JSON_VALUE)
  public RecipientsResponseDto findRecipientsOf(@PathVariable(ApiPaths.EXPERIMENT_ID) UUID id) {
    return mapper.toDto(service.findRecipientsOf(id));
  }

  @Operation(
      summary = "Replace the Recipients of an experiment",
      description =
          "Stores the whole list as sent and answers like the GET."
              + " An empty list is valid and means nobody gets the alarms. PIs added to the"
              + " experiment later are not added to a saved list. Saved users who lost access to"
              + " the experiment are hidden: left out of the answer, but kept stored, so they get"
              + " the alarms again once their access is back. Their ids are no candidates, sending"
              + " one gives a 422.")
  @ApiResponse(responseCode = "200", description = "Successfully replaced recipients")
  @ApiResponse(responseCode = "400", description = "The body is no JSON object or holds no UUIDs")
  @ApiResponse(responseCode = "403", description = "The caller may not write the experiment")
  @ApiResponse(responseCode = "404", description = "The experiment does not exist")
  @ApiResponse(
      responseCode = "422",
      description = "The list or one of its ids is missing, or an id is no Recipient candidate")
  @ApiResponse(
      responseCode = "502",
      description =
          "Keycloak refused to show users, its permissions for MONTEIS are misconfigured, nothing"
              + " was stored")
  @ApiResponse(responseCode = "503", description = "Keycloak is unavailable, nothing was stored")
  @PutMapping(
      path = ApiPaths.EXPERIMENT_RECIPIENTS,
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public RecipientsResponseDto replaceRecipientsOf(
      @PathVariable(ApiPaths.EXPERIMENT_ID) UUID id, @Valid @RequestBody RecipientIdsDto dto) {
    return mapper.toDto(service.replaceRecipientsOf(id, Set.copyOf(dto.userIds())));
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
    return mapper.toDtos(closelyMonitoredService.recipients());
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
    return mapper.toDtos(closelyMonitoredService.replace(Set.copyOf(dto.userIds())));
  }
}
