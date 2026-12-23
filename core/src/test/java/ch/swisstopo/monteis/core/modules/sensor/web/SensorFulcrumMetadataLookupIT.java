package ch.swisstopo.monteis.core.modules.sensor.web;

import static ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.COORDINATES_INCOMPLETE_RECORD_ID;
import static ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.NOT_A_SENSOR_RECORD_ID;
import static ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.TITLE_INVALID_RECORD_ID;
import static ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.UNKNOWN_RECORD_ID;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration;
import ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.FulcrumStub;
import ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.QueryFailure;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IT
@AutoConfigureMockMvc
@Import(FulcrumStubConfiguration.class)
@TestPropertySource(properties = "monteis.fulcrum.enabled=true")
class SensorFulcrumMetadataLookupIT {

  private static final UUID IN_FULCRUM = UUID.fromString("29d8aee7-d9c6-4459-ac9d-bbd6e10f6518");

  @Autowired private MockMvc mockMvc;
  @Autowired private FulcrumStub fulcrum;

  @AfterEach
  void resetTheStub() {
    fulcrum.resetQueries();
  }

  @Test
  void should_return_the_name_and_coordinates_fulcrum_holds() throws Exception {
    // when / then
    lookUp(IN_FULCRUM)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {
                      "fulcrumId": "29d8aee7-d9c6-4459-ac9d-bbd6e10f6518",
                      "name": "E2E STUB SENSOR",
                      "coordinates": {"x": 2579321.0, "y": 1247865.0, "z": 512.0}
                    }
                    """,
                    JsonCompareMode.STRICT));
  }

  @Test
  void should_answer_not_found_when_fulcrum_has_no_such_record() throws Exception {
    // when / then
    lookUp(UNKNOWN_RECORD_ID)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.messageKey").value("fulcrum.sensor.not-found"));
  }

  @Test
  void should_answer_not_found_when_the_record_is_no_sensor() throws Exception {
    // when / then
    lookUp(NOT_A_SENSOR_RECORD_ID)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.messageKey").value("fulcrum.sensor.not-found"));
  }

  @Test
  void should_name_the_missing_axes_when_the_coordinates_are_incomplete() throws Exception {
    // when / then
    lookUp(COORDINATES_INCOMPLETE_RECORD_ID)
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.messageKey").value("sensor.fulcrum.coordinatesMissing"))
        .andExpect(jsonPath("$.params.missing").value("z"));
  }

  @Test
  void should_reject_a_title_that_cannot_be_a_sensor_name() throws Exception {
    // when / then
    lookUp(TITLE_INVALID_RECORD_ID)
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.messageKey").value("sensor.fulcrum.nameInvalid"));
  }

  @ParameterizedTest
  @EnumSource(
      value = QueryFailure.class,
      names = {"UNREACHABLE", "TOKEN_REJECTED"})
  void should_answer_bad_gateway_when_fulcrum_cannot_be_read(QueryFailure failure)
      throws Exception {
    // given
    fulcrum.failQueriesWith(failure);

    // when / then
    lookUp(IN_FULCRUM)
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.messageKey").value("error.system.internal"));
  }

  @Test
  void should_reject_a_malformed_fulcrum_id() throws Exception {
    // when / then
    mockMvc
        .perform(
            get("/api/fulcrum/sensors/{fulcrumId}", "not-a-uuid")
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isBadRequest());
  }

  private ResultActions lookUp(UUID fulcrumId) throws Exception {
    return mockMvc.perform(
        get("/api/fulcrum/sensors/{fulcrumId}", fulcrumId)
            .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())));
  }
}
