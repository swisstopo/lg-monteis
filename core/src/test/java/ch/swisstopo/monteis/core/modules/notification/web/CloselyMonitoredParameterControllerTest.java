package ch.swisstopo.monteis.core.modules.notification.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.notification.query.ParameterAlarmRowQuery;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredParameterService;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto.ParameterAlarmRowLatestReadingDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto.ParameterAlarmRowParameterDto;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.MainExperimentRefDto;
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

  private static final String CLOSELY_MONITORED_PARAMETERS = "/api/closely-monitored/parameters";

  private static final ParameterAlarmRowResponseDto TEMPERATURE =
      new ParameterAlarmRowResponseDto(
          UUID.fromString("00000000-0000-7000-8000-000000000201"),
          "monteis-001",
          true,
          new MainExperimentRefDto(
              UUID.fromString("00000000-0000-7000-8000-000000000101"), "Mont Terri Alpha"),
          "SOL_EXPERTS__TEMP-1__temperature",
          new ParameterAlarmRowParameterDto(
              UUID.fromString("00000000-0000-7000-8000-000000000401"),
              "Temperature Param",
              false,
              Unit.KELVIN),
          new ParameterAlarmRowLatestReadingDto(
              OffsetDateTime.of(2026, 11, 16, 8, 30, 0, 0, ZoneOffset.UTC),
              12.5,
              MeasurementStatus.CORRECT));

  private static final ParameterAlarmRowResponseDto WITHOUT_READING_OR_EXPERIMENT =
      new ParameterAlarmRowResponseDto(
          UUID.fromString("00000000-0000-7000-8000-000000000205"),
          "ADMIN",
          false,
          null,
          null,
          new ParameterAlarmRowParameterDto(
              UUID.fromString("00000000-0000-7000-8000-000000000405"), null, true, Unit.METER),
          null);

  @Autowired private MockMvc mockMvc;

  @MockitoBean private ParameterAlarmRowQuery query;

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
        .andExpect(jsonPath("$[0].sensorId").value(TEMPERATURE.sensorId().toString()))
        .andExpect(jsonPath("$[0].name").value("monteis-001"))
        .andExpect(jsonPath("$[0].active").value(true))
        .andExpect(
            jsonPath("$[0].mainExperiment.id").value(TEMPERATURE.mainExperiment().id().toString()))
        .andExpect(jsonPath("$[0].mainExperiment.name").value("Mont Terri Alpha"))
        .andExpect(jsonPath("$[0].dasKey").value("SOL_EXPERTS__TEMP-1__temperature"))
        .andExpect(jsonPath("$[0].parameter.id").value(TEMPERATURE.parameter().id().toString()))
        .andExpect(jsonPath("$[0].parameter.name").value("Temperature Param"))
        .andExpect(jsonPath("$[0].parameter.active").value(false))
        .andExpect(jsonPath("$[0].latestReading.timestamp").value("2026-11-16T08:30:00Z"))
        .andExpect(jsonPath("$[0].latestReading.status").value("CORRECT"))
        .andExpect(jsonPath("$[1].parameter.name").doesNotExist())
        .andExpect(jsonPath("$[1].dasKey").doesNotExist())
        .andExpect(jsonPath("$[1].latestReading").doesNotExist())
        .andExpect(jsonPath("$[1].mainExperiment").doesNotExist());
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
