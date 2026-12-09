package ch.swisstopo.monteis.core.modules.notification.web;

import static ch.swisstopo.monteis.core.itconfig.PrivilegeLevel.ASSIGNED_EXPERIMENT;
import static ch.swisstopo.monteis.core.itconfig.PrivilegeLevel.OTHER_EXPERIMENT;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.experiment.domain.Experiment;
import ch.swisstopo.monteis.core.modules.experiment.domain.ExperimentRepository;
import ch.swisstopo.monteis.core.modules.notification.query.ParameterAlarmRowQuery;
import ch.swisstopo.monteis.core.modules.notification.service.NotifyingParameterService;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@ControllerTest(NotifyingParameterController.class)
@Import(NotifyingParameterService.class)
class NotifyingParameterControllerTest {

  private static final String NOTIFYING_PARAMETERS = "/api/experiments/{id}/notifying-parameters";

  private static final ParameterAlarmRowResponseDto TEMPERATURE =
      new ParameterAlarmRowResponseDto(
          UUID.fromString("00000000-0000-7000-8000-000000000201"),
          "monteis-001",
          true,
          new MainExperimentRefDto(ASSIGNED_EXPERIMENT, "Mont Terri Alpha"),
          "SOL_EXPERTS__TEMP-1__temperature",
          new ParameterAlarmRowParameterDto(
              UUID.fromString("00000000-0000-7000-8000-000000000401"),
              "Temperature Param",
              false,
              Unit.KELVIN),
          new ParameterAlarmRowLatestReadingDto(
              OffsetDateTime.of(2026, 11, 16, 8, 30, 0, 0, ZoneOffset.UTC),
              12.5,
              MeasurementStatus.TOO_LOW));

  private static final ParameterAlarmRowResponseDto WITHOUT_READING =
      new ParameterAlarmRowResponseDto(
          UUID.fromString("00000000-0000-7000-8000-000000000202"),
          "monteis-002",
          true,
          null,
          "SOL_EXPERTS__PRESS-1&2__pressure",
          new ParameterAlarmRowParameterDto(
              UUID.fromString("00000000-0000-7000-8000-000000000402"),
              "Pressure Param",
              true,
              Unit.KILOGRAM),
          null);

  @Autowired private MockMvc mockMvc;

  @MockitoBean private ExperimentRepository experimentRepository;
  @MockitoBean private ParameterAlarmRowQuery query;

  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"MONTEIS_ADMIN", "EXPERIMENT_PI"})
  void should_list_the_notifying_parameters_for_a_writer_of_the_experiment(PrivilegeLevel level)
      throws Exception {
    // given
    given(query.findNotifyingParametersOf(ASSIGNED_EXPERIMENT))
        .willReturn(List.of(TEMPERATURE, WITHOUT_READING));

    // when / then
    mockMvc
        .perform(
            get(NOTIFYING_PARAMETERS, ASSIGNED_EXPERIMENT)
                .with(authentication(level.authentication())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].sensorId").value(TEMPERATURE.sensorId().toString()))
        .andExpect(jsonPath("$[0].name").value("monteis-001"))
        .andExpect(jsonPath("$[0].active").value(true))
        .andExpect(jsonPath("$[0].mainExperiment.name").value("Mont Terri Alpha"))
        .andExpect(jsonPath("$[0].dasKey").value("SOL_EXPERTS__TEMP-1__temperature"))
        .andExpect(jsonPath("$[0].parameter.id").value(TEMPERATURE.parameter().id().toString()))
        .andExpect(jsonPath("$[0].parameter.name").value("Temperature Param"))
        .andExpect(jsonPath("$[0].parameter.active").value(false))
        .andExpect(jsonPath("$[0].parameter.unit").value("KELVIN"))
        .andExpect(jsonPath("$[0].latestReading.timestamp").value("2026-11-16T08:30:00Z"))
        .andExpect(jsonPath("$[0].latestReading.value").value(12.5))
        .andExpect(jsonPath("$[0].latestReading.status").value("TOO_LOW"))
        .andExpect(jsonPath("$[1].mainExperiment").doesNotExist())
        .andExpect(jsonPath("$[1].latestReading").doesNotExist());
  }

  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"BASISROLLE", "EXPERIMENT_USER"})
  void should_forbid_a_caller_without_write_access(PrivilegeLevel level) throws Exception {
    // when / then
    mockMvc
        .perform(
            get(NOTIFYING_PARAMETERS, ASSIGNED_EXPERIMENT)
                .with(authentication(level.authentication())))
        .andExpect(status().isForbidden());

    then(query).shouldHaveNoInteractions();
  }

  @Test
  void should_forbid_a_pi_of_another_experiment() throws Exception {
    // when / then
    mockMvc
        .perform(
            get(NOTIFYING_PARAMETERS, OTHER_EXPERIMENT)
                .with(authentication(PrivilegeLevel.EXPERIMENT_PI.authentication())))
        .andExpect(status().isForbidden());

    then(query).shouldHaveNoInteractions();
  }

  @Test
  void should_answer_404_for_an_unknown_experiment() throws Exception {
    // given
    UUID unknown = UUID.randomUUID();
    willThrow(new ObjectNotFoundException(Experiment.class))
        .given(experimentRepository)
        .requireWritable(unknown);

    // when / then
    mockMvc
        .perform(
            get(NOTIFYING_PARAMETERS, unknown)
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.messageKey").value("object.not-found"));
  }

  @Test
  void should_forbid_a_pi_who_only_reads_the_experiment() throws Exception {
    // given
    willThrow(new AccessDeniedException("read only"))
        .given(experimentRepository)
        .requireWritable(ASSIGNED_EXPERIMENT);

    // when / then
    mockMvc
        .perform(
            get(NOTIFYING_PARAMETERS, ASSIGNED_EXPERIMENT)
                .with(authentication(PrivilegeLevel.EXPERIMENT_PI.authentication())))
        .andExpect(status().isForbidden());

    then(query).shouldHaveNoInteractions();
  }
}
