package ch.swisstopo.monteis.core.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.swisstopo.monteis.core.infrastructure.query.PagedRequestParser;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUserWebMapper;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.modules.experiment.query.ExperimentCsvExportQueryRepository;
import ch.swisstopo.monteis.core.modules.experiment.service.ExperimentDocumentService;
import ch.swisstopo.monteis.core.modules.experiment.service.ExperimentOwnerService;
import ch.swisstopo.monteis.core.modules.experiment.service.ExperimentService;
import ch.swisstopo.monteis.core.modules.experiment.web.ExperimentDocumentWebMapper;
import ch.swisstopo.monteis.core.modules.experiment.web.ExperimentWebMapper;
import ch.swisstopo.monteis.core.modules.fulcrumdocument.service.FulcrumDocumentService;
import ch.swisstopo.monteis.core.modules.fulcrumdocument.service.FulcrumDocumentSyncRunner;
import ch.swisstopo.monteis.core.modules.fulcrumdocument.web.FulcrumDocumentWebMapper;
import ch.swisstopo.monteis.core.modules.measurement.query.MeasurementCsvExportQueryRepository;
import ch.swisstopo.monteis.core.modules.measurement.service.MeasurementService;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredParameterService;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredRecipientService;
import ch.swisstopo.monteis.core.modules.notification.service.NotifyingParameterService;
import ch.swisstopo.monteis.core.modules.notification.service.RecipientService;
import ch.swisstopo.monteis.core.modules.notification.web.RecipientWebMapper;
import ch.swisstopo.monteis.core.modules.organisation.query.OrganisationCsvExportQueryRepository;
import ch.swisstopo.monteis.core.modules.organisation.service.OrganisationService;
import ch.swisstopo.monteis.core.modules.organisation.web.OrganisationWebMapper;
import ch.swisstopo.monteis.core.modules.sensor.query.SensorCsvExportQueryRepository;
import ch.swisstopo.monteis.core.modules.sensor.query.SensorParameterRowQueryRepository;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorDocumentService;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorFulcrumMetadataService;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorFulcrumRefreshService;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorService;
import ch.swisstopo.monteis.core.modules.sensor.web.SensorDocumentWebMapper;
import ch.swisstopo.monteis.core.modules.sensor.web.SensorFulcrumMetadataWebMapper;
import ch.swisstopo.monteis.core.modules.sensor.web.SensorWebMapper;
import ch.swisstopo.monteis.core.modules.visualization.service.TilesetService;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every application controller mapping is covered by an explicit request rule (BR4.9, NFR1.1):
 * the mappings Spring registers must equal {@link #EXPECTED} exactly, so a new endpoint fails this
 * test until someone decides which {@link SecurityConfig} rule it falls under and adds it here.
 * Whether the rules themselves hold for each privilege level is {@code
 * SecurityConfigAuthorizationTest}'s job.
 */
@ControllerTest
class EndpointCoverageTest {

  private static final Set<String> EXPECTED =
      Set.of(
          "GET /api/experiments",
          "GET /api/experiments/all",
          "GET /api/experiments/csv",
          "GET /api/experiments/{id}",
          "PUT /api/experiments/{id}",
          "GET /api/experiments/owners",
          "GET /api/experiments/{id}/owner-candidates",
          "GET /api/experiments/{id}/notifying-parameters",
          "GET /api/experiments/{id}/recipients",
          "PUT /api/experiments/{id}/recipients",
          "GET /api/closely-monitored/parameters",
          "GET /api/closely-monitored/recipients",
          "PUT /api/closely-monitored/recipients",
          "POST /api/experiments",
          "GET /api/organisations",
          "GET /api/organisations/all",
          "GET /api/organisations/csv",
          "GET /api/organisations/{id}",
          "POST /api/organisations",
          "PUT /api/organisations/{id}",
          "GET /api/experiments/{id}/documents",
          "POST /api/experiments/{id}/documents",
          "GET /api/experiments/{id}/documents/{documentId}/content",
          "DELETE /api/experiments/{id}/documents/{documentId}",
          "GET /api/fulcrum-documents",
          "GET /api/fulcrum-documents/{documentId}/content",
          "GET /api/fulcrum-sync",
          "POST /api/fulcrum-sync",
          "GET /api/fulcrum/sensors/{fulcrumId}",
          "GET /api/sensors",
          "GET /api/sensors/{id}",
          "GET /api/sensors/csv",
          "GET /api/sensors/formulas",
          "GET /api/sensors/types",
          "POST /api/sensors",
          "PUT /api/sensors/{id}",
          "POST /api/sensors/republish-config",
          "GET /api/sensors/{id}/documents",
          "POST /api/sensors/{id}/documents",
          "GET /api/sensors/{id}/documents/{documentId}/content",
          "DELETE /api/sensors/{id}/documents/{documentId}",
          "POST /api/sensors/fulcrum-refresh",
          "GET /api/measurements",
          "GET /api/measurements/csv",
          "GET /api/measurements/charts/data",
          "GET /api/measurements/sensors/{id}",
          "GET /api/me",
          "POST /api/tilesets",
          "GET /api/tilesets/current",
          "GET /api/tilesets/{tilesetId}/{fileName}");

  @Autowired private RequestMappingHandlerMapping handlerMapping;

  @MockitoBean private ExperimentService experimentService;
  @MockitoBean private ExperimentOwnerService experimentOwnerService;
  @MockitoBean private ExperimentWebMapper experimentWebMapper;
  @MockitoBean private ExperimentCsvExportQueryRepository experimentCsvExportQueryRepository;
  @MockitoBean private OrganisationService organisationService;
  @MockitoBean private OrganisationWebMapper organisationWebMapper;
  @MockitoBean private OrganisationCsvExportQueryRepository organisationCsvExportQueryRepository;
  @MockitoBean private ExperimentDocumentService experimentDocumentService;
  @MockitoBean private ExperimentDocumentWebMapper experimentDocumentWebMapper;
  @MockitoBean private NotifyingParameterService notifyingParameterService;
  @MockitoBean private CloselyMonitoredParameterService closelyMonitoredParameterService;
  @MockitoBean private RecipientService recipientService;
  @MockitoBean private CloselyMonitoredRecipientService closelyMonitoredRecipientService;
  @MockitoBean private RecipientWebMapper recipientWebMapper;
  @MockitoBean private DirectoryUserWebMapper directoryUserWebMapper;
  @MockitoBean private FulcrumDocumentService fulcrumDocumentService;
  @MockitoBean private FulcrumDocumentSyncRunner fulcrumDocumentSyncRunner;
  @MockitoBean private FulcrumDocumentWebMapper fulcrumDocumentWebMapper;
  @MockitoBean private SensorService sensorService;
  @MockitoBean private SensorFulcrumRefreshService sensorFulcrumRefreshService;
  @MockitoBean private SensorWebMapper sensorWebMapper;
  @MockitoBean private SensorFulcrumMetadataService sensorFulcrumMetadataService;
  @MockitoBean private SensorFulcrumMetadataWebMapper sensorFulcrumMetadataWebMapper;
  @MockitoBean private SensorCsvExportQueryRepository sensorCsvExportQueryRepository;
  @MockitoBean private SensorParameterRowQueryRepository sensorParameterRowQueryRepository;
  @MockitoBean private SensorDocumentService sensorDocumentService;
  @MockitoBean private SensorDocumentWebMapper sensorDocumentWebMapper;
  @MockitoBean private MeasurementService measurementService;
  @MockitoBean private MeasurementCsvExportQueryRepository measurementCsvExportQueryRepository;
  @MockitoBean private PagedRequestParser pagedRequestParser;
  @MockitoBean private TilesetService tileUploadService;
  @MockitoBean private Clock clock;

  @Test
  void should_have_an_explicit_rule_for_every_application_mapping() {
    assertEquals(new TreeSet<>(EXPECTED), applicationMappings());
  }

  /** "METHOD pattern" of every mapping of a controller in this application. */
  private Set<String> applicationMappings() {
    Set<String> mappings = new TreeSet<>();
    for (Map.Entry<RequestMappingInfo, HandlerMethod> entry :
        handlerMapping.getHandlerMethods().entrySet()) {
      HandlerMethod handler = entry.getValue();
      if (!handler.getBeanType().getPackageName().startsWith("ch.swisstopo.monteis")) {
        continue; // framework mappings such as /error
      }
      Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
      assertTrue(
          !methods.isEmpty(),
          handler + " accepts every HTTP method; declare the method so a rule can apply");
      for (String pattern : entry.getKey().getPatternValues()) {
        for (RequestMethod method : methods) {
          mappings.add(method.name() + " " + pattern);
        }
      }
    }
    return mappings;
  }
}
