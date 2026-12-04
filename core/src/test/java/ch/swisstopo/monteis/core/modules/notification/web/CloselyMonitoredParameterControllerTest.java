package ch.swisstopo.monteis.core.modules.notification.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.notification.query.CloselyMonitoredParameterQuery;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredParameterService;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.CloselyMonitoredParameterResponseDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.SensorParameterRefDto;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@ControllerTest(CloselyMonitoredParameterController.class)
@Import(CloselyMonitoredParameterService.class)
class CloselyMonitoredParameterControllerTest {

  private static final String CLOSELY_MONITORED_PARAMETERS = "/api/closely-monitored-parameters";

  private static final CloselyMonitoredParameterResponseDto TEMPERATURE =
      new CloselyMonitoredParameterResponseDto(
          new SensorParameterRefDto(
              UUID.fromString("00000000-0000-7000-8000-000000000401"),
              "monteis-001",
              "Temperature Param",
              "SOL_EXPERTS__TEMP-1__temperature",
              true,
              false),
          OffsetDateTime.of(2026, 11, 16, 8, 30, 0, 0, ZoneOffset.UTC),
          "Mont Terri Alpha");

  private static final CloselyMonitoredParameterResponseDto WITHOUT_READING_OR_EXPERIMENT =
      new CloselyMonitoredParameterResponseDto(
          new SensorParameterRefDto(
              UUID.fromString("00000000-0000-7000-8000-000000000405"),
              "ADMIN",
              null,
              null,
              false,
              true),
          null,
          null);

  @Autowired private MockMvc mockMvc;

  @MockitoBean private CloselyMonitoredParameterQuery query;

  @Test
  void should_list_the_closely_monitored_parameters_for_a_monteis_admin() throws Exception {
    // given
    given(query.findCloselyMonitoredParameters())
        .willReturn(List.of(TEMPERATURE, WITHOUT_READING_OR_EXPERIMENT));

    // when / then
    mockMvc
        .perform(
            get(CLOSELY_MONITORED_PARAMETERS)
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(
            jsonPath("$[0].sensorParameterId")
                .value(TEMPERATURE.sensorParameter().sensorParameterId().toString()))
        .andExpect(jsonPath("$[0].sensorName").value("monteis-001"))
        .andExpect(jsonPath("$[0].sensorParameterName").value("Temperature Param"))
        .andExpect(jsonPath("$[0].dasKey").value("SOL_EXPERTS__TEMP-1__temperature"))
        .andExpect(jsonPath("$[0].latestReadingTimestamp").value("2026-11-16T08:30:00Z"))
        .andExpect(jsonPath("$[0].sensorActive").value(true))
        .andExpect(jsonPath("$[0].sensorParameterActive").value(false))
        .andExpect(jsonPath("$[0].mainExperimentName").value("Mont Terri Alpha"))
        .andExpect(jsonPath("$[1].sensorParameterName").doesNotExist())
        .andExpect(jsonPath("$[1].dasKey").doesNotExist())
        .andExpect(jsonPath("$[1].latestReadingTimestamp").doesNotExist())
        .andExpect(jsonPath("$[1].mainExperimentName").doesNotExist());
  }

  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"MONTEIS_ADMIN"},
      mode = EnumSource.Mode.EXCLUDE)
  void should_forbid_everyone_but_a_monteis_admin(PrivilegeLevel level) throws Exception {
    // when / then
    mockMvc
        .perform(get(CLOSELY_MONITORED_PARAMETERS).with(authentication(level.authentication())))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.messageKey").value("access.denied"));

    then(query).shouldHaveNoInteractions();
  }
}
