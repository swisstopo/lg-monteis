package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAs;
import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAsAdmin;
import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.runAsAdmin;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.EXPERIMENT_SENSOR;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured.SENSOR_READING_SECURED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.itconfig.SeedData;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.MainExperimentRefDto;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

// seed: Alpha = TEMP-1 (401, main Alpha), PRESS-1&2 (402, also on Beta), 10 bulk sensors without
// readings (bulk-sensor-1 with 2 parameters); Beta = PRESS-1&2, DISP-2 (403), FLOW-2 (404);
// ADMIN (405) has readings, no main experiment. Notification active: only 401 and 402
@IT
class ParameterAlarmRowQueryRepositoryIT {

  private static final UUID TEMP_1_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000401");
  private static final UUID PRESS_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000402");
  private static final UUID DISP_2_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000403");
  private static final UUID ADMIN_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000405");
  private static final UUID PRESS_SENSOR = UUID.fromString("00000000-0000-7000-8000-000000000202");
  private static final String ALPHA_NAME = "Mont Terri Alpha";
  private static final UUID ADMIN_SENSOR = UUID.fromString("00000000-0000-7000-8000-000000000205");

  @Autowired private ParameterAlarmRowQueryRepository repository;
  @Autowired private DSLContext dsl;

  @Test
  void should_list_only_the_notification_active_parameters_of_the_experiment() {
    // when
    List<UUID> alpha =
        callAsAdmin(() -> idsOf(repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA)));
    List<UUID> beta =
        callAsAdmin(() -> idsOf(repository.findNotifyingParametersOf(SeedData.EXPERIMENT_BETA)));

    // then
    assertThat(alpha).containsExactly(TEMP_1_PARAM, PRESS_PARAM);
    assertThat(beta).containsExactly(PRESS_PARAM);
  }

  @Test
  @Transactional
  void should_drop_a_parameter_once_its_notification_is_switched_off() {
    // given
    callAsAdmin(() ->
        dsl.update(SENSOR_PARAMETER)
            .set(SENSOR_PARAMETER.NOTIFICATION_ACTIVE, false)
            .where(SENSOR_PARAMETER.ID.eq(TEMP_1_PARAM))
            .execute());

    // when
    List<UUID> alpha =
        callAsAdmin(() -> idsOf(repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA)));

    // then
    assertThat(alpha).containsExactly(PRESS_PARAM);
  }

  @Test
  void should_list_a_shared_sensor_on_every_experiment_it_is_linked_to() {
    // when
    List<UUID> alpha =
        callAsAdmin(() -> idsOf(repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA)));
    List<UUID> beta =
        callAsAdmin(() -> idsOf(repository.findNotifyingParametersOf(SeedData.EXPERIMENT_BETA)));

    // then
    assertThat(alpha).contains(PRESS_PARAM, TEMP_1_PARAM).doesNotContain(DISP_2_PARAM);
    assertThat(beta).contains(PRESS_PARAM).doesNotContain(TEMP_1_PARAM);
  }

  @Test
  @Transactional
  void should_order_by_sensor_name_then_parameter_name() {
    // given
    callAsAdmin(() -> switchOnEveryParameterOf(SeedData.EXPERIMENT_ALPHA));

    // when
    List<ParameterAlarmRowResponseDto> parameters =
        callAsAdmin(() -> repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA));

    // then
    assertThat(parameters).hasSize(13);
    assertThat(parameters.subList(0, 2))
        .extracting(parameter -> parameter.name(), parameter -> parameter.parameter().name())
        .containsExactly(
            tuple("bulk-sensor-1", "Bulk Param"), tuple("bulk-sensor-1", "Bulk Param 2"));
    assertThat(parameters.getLast().name()).isEqualTo("monteis-002");
  }

  @Test
  @Transactional
  void should_list_a_parameter_without_a_reading_with_an_empty_latest_reading() {
    // given
    callAsAdmin(() -> switchOnEveryParameterOf(SeedData.EXPERIMENT_ALPHA));

    // when
    ParameterAlarmRowResponseDto bulk =
        callAsAdmin(() -> repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA))
            .getFirst();

    // then
    assertThat(bulk.name()).isEqualTo("bulk-sensor-1");
    assertThat(bulk.dasKey()).isEqualTo("SOL_EXPERTS__BULK-1__BULK-P1");
    assertThat(bulk.parameter().unit()).isEqualTo(Unit.METER);
    assertThat(bulk.latestReading()).isNull();
  }

  @Test
  @Transactional
  void should_carry_the_latest_reading_and_its_measurement_state() {
    // given
    var newest =
        callAsAdmin(() ->
            dsl.select(
                    SENSOR_READING_SECURED.TIMESTAMP,
                    SENSOR_READING_SECURED.NORM_VALUE,
                    SENSOR_READING_SECURED.STATUS)
                .from(SENSOR_READING_SECURED)
                .where(SENSOR_READING_SECURED.SENSOR_PARAMETER_ID.eq(TEMP_1_PARAM))
                .orderBy(SENSOR_READING_SECURED.TIMESTAMP.desc())
                .limit(1)
                .fetchSingle());

    // when
    ParameterAlarmRowResponseDto temperature =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, TEMP_1_PARAM));

    // then
    assertThat(temperature.name()).isEqualTo("monteis-001");
    assertThat(temperature.parameter().name()).isEqualTo("Temperature Param");
    assertThat(temperature.dasKey()).isEqualTo("SOL_EXPERTS__TEMP-1__temperature");
    assertThat(temperature.parameter().unit()).isEqualTo(Unit.KELVIN);
    assertThat(temperature.latestReading().timestamp()).isEqualTo(newest.value1());
    assertThat(temperature.latestReading().value()).isEqualTo(newest.value2());
    assertThat(temperature.latestReading().status())
        .isEqualTo(MeasurementStatus.fromDbValue(newest.value3().getLiteral()));
  }

  @Test
  @Transactional
  void should_carry_the_active_flags_of_sensor_and_parameter() {
    // given
    callAsAdmin(() -> {
      dsl.update(SENSOR_PARAMETER)
          .set(SENSOR_PARAMETER.ACTIVE, false)
          .where(SENSOR_PARAMETER.ID.eq(TEMP_1_PARAM))
          .execute();
      return dsl.update(SENSORS)
          .set(SENSORS.ACTIVE, false)
          .where(SENSORS.ID.eq(PRESS_SENSOR))
          .execute();
    });

    // when
    ParameterAlarmRowResponseDto temperature =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, TEMP_1_PARAM));
    ParameterAlarmRowResponseDto pressure =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, PRESS_PARAM));

    // then
    assertThat(temperature.active()).isTrue();
    assertThat(temperature.parameter().active()).isFalse();
    assertThat(pressure.sensorId()).isEqualTo(PRESS_SENSOR);
    assertThat(pressure.active()).isFalse();
    assertThat(pressure.parameter().active()).isTrue();
  }

  @Test
  void should_carry_the_main_experiment_of_the_sensor() {
    // when
    ParameterAlarmRowResponseDto temperature =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, TEMP_1_PARAM));

    // then
    assertThat(temperature.mainExperiment())
        .isEqualTo(new MainExperimentRefDto(SeedData.EXPERIMENT_ALPHA, "Mont Terri Alpha"));
  }

  @Test
  @Transactional
  void should_carry_no_main_experiment_for_a_sensor_without_one() {
    // given
    callAsAdmin(() -> {
      dsl.insertInto(EXPERIMENT_SENSOR)
          .set(EXPERIMENT_SENSOR.EXPERIMENT_ID, SeedData.EXPERIMENT_GAMMA)
          .set(EXPERIMENT_SENSOR.SENSOR_ID, ADMIN_SENSOR)
          .execute();
      return dsl.update(SENSOR_PARAMETER)
          .set(SENSOR_PARAMETER.NOTIFICATION_ACTIVE, true)
          .where(SENSOR_PARAMETER.ID.eq(ADMIN_PARAM))
          .execute();
    });

    // when
    ParameterAlarmRowResponseDto admin =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_GAMMA, ADMIN_PARAM));

    // then
    assertThat(admin.name()).isEqualTo("ADMIN");
    assertThat(admin.mainExperiment()).isNull();
  }

  @Test
  void should_list_the_parameters_for_a_pi_of_the_experiment() {
    // when
    List<ParameterAlarmRowResponseDto> parameters =
        callAs(
            PrivilegeLevel.EXPERIMENT_PI.authentication(),
            () -> repository.findNotifyingParametersOf(PrivilegeLevel.ASSIGNED_EXPERIMENT));

    // then
    assertThat(parameters)
        .extracting(parameter -> parameter.parameter().id())
        .containsExactly(TEMP_1_PARAM, PRESS_PARAM);
  }

  @Test
  @Transactional
  void should_list_only_the_closely_monitored_parameters() {
    // given
    runAsAdmin(() -> {
      unmarkEveryCloselyMonitored();
      markCloselyMonitored(DISP_2_PARAM);
    });

    // when
    List<UUID> ids = callAsAdmin(() -> idsOf(repository.findCloselyMonitoredParameters()));

    // then
    assertThat(ids).containsExactly(DISP_2_PARAM);
  }

  @Test
  @Transactional
  void should_leave_out_a_notification_active_parameter_that_is_not_closely_monitored() {
    // given
    runAsAdmin(() -> {
      unmarkEveryCloselyMonitored();
      markCloselyMonitored(TEMP_1_PARAM);
      dsl.update(SENSOR_PARAMETER)
          .set(SENSOR_PARAMETER.NOTIFICATION_ACTIVE, true)
          .where(SENSOR_PARAMETER.ID.eq(PRESS_PARAM))
          .execute();
    });

    // when
    List<UUID> ids = callAsAdmin(() -> idsOf(repository.findCloselyMonitoredParameters()));

    // then
    assertThat(ids).containsExactly(TEMP_1_PARAM);
  }

  @Test
  @Transactional
  void should_carry_the_main_experiment_and_the_latest_reading() {
    // given
    runAsAdmin(() -> markCloselyMonitored(TEMP_1_PARAM));
    OffsetDateTime newest =
        callAsAdmin(() ->
            dsl.select(SENSOR_READING_SECURED.TIMESTAMP)
                .from(SENSOR_READING_SECURED)
                .where(SENSOR_READING_SECURED.SENSOR_PARAMETER_ID.eq(TEMP_1_PARAM))
                .orderBy(SENSOR_READING_SECURED.TIMESTAMP.desc())
                .limit(1)
                .fetchSingle(SENSOR_READING_SECURED.TIMESTAMP));

    // when
    ParameterAlarmRowResponseDto temperature =
        callAsAdmin(() -> findCloselyMonitored(TEMP_1_PARAM));

    // then
    assertThat(temperature.name()).isEqualTo("monteis-001");
    assertThat(temperature.parameter().name()).isEqualTo("Temperature Param");
    assertThat(temperature.dasKey()).isEqualTo("SOL_EXPERTS__TEMP-1__temperature");
    assertThat(temperature.latestReading().timestamp()).isEqualTo(newest);
    assertThat(temperature.active()).isTrue();
    assertThat(temperature.parameter().active()).isTrue();
    assertThat(temperature.mainExperiment().id()).isEqualTo(SeedData.EXPERIMENT_ALPHA);
    assertThat(temperature.mainExperiment().name()).isEqualTo(ALPHA_NAME);
  }

  @Test
  @Transactional
  void should_list_a_parameter_linked_to_several_experiments_once() {
    // given
    runAsAdmin(() -> markCloselyMonitored(PRESS_PARAM));

    // when
    List<UUID> ids = callAsAdmin(() -> idsOf(repository.findCloselyMonitoredParameters()));

    // then
    assertThat(ids).containsOnlyOnce(PRESS_PARAM);
  }

  @Test
  @Transactional
  void should_leave_the_main_experiment_empty_for_a_sensor_without_one() {
    // given
    runAsAdmin(() -> markCloselyMonitored(ADMIN_PARAM));

    // when
    ParameterAlarmRowResponseDto admin = callAsAdmin(() -> findCloselyMonitored(ADMIN_PARAM));

    // then
    assertThat(admin.name()).isEqualTo("ADMIN");
    assertThat(admin.mainExperiment()).isNull();
    assertThat(admin.latestReading()).isNotNull();
  }

  @Test
  @Transactional
  void should_leave_the_latest_timestamp_empty_for_a_parameter_without_a_reading() {
    // given
    UUID bulkParam =
        callAsAdmin(() ->
            dsl.select(SENSOR_PARAMETER.ID)
                .from(SENSOR_PARAMETER)
                .join(SENSORS)
                .on(SENSOR_PARAMETER.SENSOR_ID.eq(SENSORS.ID))
                .where(SENSORS.NAME.eq("bulk-sensor-2"))
                .fetchSingle(SENSOR_PARAMETER.ID));
    runAsAdmin(() -> markCloselyMonitored(bulkParam));

    // when
    ParameterAlarmRowResponseDto bulk = callAsAdmin(() -> findCloselyMonitored(bulkParam));

    // then
    assertThat(bulk.dasKey()).isEqualTo("SOL_EXPERTS__BULK-2__BULK-P1");
    assertThat(bulk.latestReading()).isNull();
    assertThat(bulk.mainExperiment().name()).isEqualTo(ALPHA_NAME);
  }

  @Test
  @Transactional
  void should_list_an_inactive_parameter_with_its_active_flag() {
    // given
    runAsAdmin(() -> {
      markCloselyMonitored(TEMP_1_PARAM);
      dsl.update(SENSOR_PARAMETER)
          .set(SENSOR_PARAMETER.ACTIVE, false)
          .where(SENSOR_PARAMETER.ID.eq(TEMP_1_PARAM))
          .execute();
    });

    // when
    ParameterAlarmRowResponseDto temperature =
        callAsAdmin(() -> findCloselyMonitored(TEMP_1_PARAM));

    // then
    assertThat(temperature.active()).isTrue();
    assertThat(temperature.parameter().active()).isFalse();
  }

  // the bulk sensors have no readings and are not Notification active in the seed
  private int switchOnEveryParameterOf(UUID experimentId) {
    return dsl.update(SENSOR_PARAMETER)
        .set(SENSOR_PARAMETER.NOTIFICATION_ACTIVE, true)
        .where(
            SENSOR_PARAMETER.SENSOR_ID.in(
                dsl.select(EXPERIMENT_SENSOR.SENSOR_ID)
                    .from(EXPERIMENT_SENSOR)
                    .where(EXPERIMENT_SENSOR.EXPERIMENT_ID.eq(experimentId))))
        .execute();
  }

  private ParameterAlarmRowResponseDto findIn(UUID experimentId, UUID sensorParameterId) {
    return repository.findNotifyingParametersOf(experimentId).stream()
        .filter(parameter -> parameter.parameter().id().equals(sensorParameterId))
        .findFirst()
        .orElseThrow();
  }

  private static List<UUID> idsOf(List<ParameterAlarmRowResponseDto> parameters) {
    return parameters.stream().map(parameter -> parameter.parameter().id()).toList();
  }

  private void unmarkEveryCloselyMonitored() {
    dsl.update(SENSOR_PARAMETER).set(SENSOR_PARAMETER.CLOSELY_MONITORED, false).execute();
  }

  // check constraint: closely monitored => special alarm limits
  private void markCloselyMonitored(UUID sensorParameterId) {
    dsl.update(SENSOR_PARAMETER)
        .set(SENSOR_PARAMETER.CLOSELY_MONITORED, true)
        .set(SENSOR_PARAMETER.LOWER_SPECIAL_ALARM_LIMIT, -10.0)
        .set(SENSOR_PARAMETER.UPPER_SPECIAL_ALARM_LIMIT, 10.0)
        .where(SENSOR_PARAMETER.ID.eq(sensorParameterId))
        .execute();
  }

  private ParameterAlarmRowResponseDto findCloselyMonitored(UUID sensorParameterId) {
    return repository.findCloselyMonitoredParameters().stream()
        .filter(parameter -> parameter.parameter().id().equals(sensorParameterId))
        .findFirst()
        .orElseThrow();
  }
}
