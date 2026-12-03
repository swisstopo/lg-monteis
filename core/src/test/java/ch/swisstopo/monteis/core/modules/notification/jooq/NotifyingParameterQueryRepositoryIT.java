package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAs;
import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAsAdmin;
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
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.NotifyingParameterResponseDto;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

// seed: Alpha = TEMP-1 (401), PRESS-1&2 (402), 10 bulk sensors without readings (bulk-sensor-1 with
// 2 parameters); Beta = PRESS-1&2 (402), DISP-2 (403), FLOW-2 (404)
// Notification active: only 401 and 402
@IT
class NotifyingParameterQueryRepositoryIT {

  private static final UUID TEMP_1_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000401");
  private static final UUID PRESS_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000402");
  private static final UUID DISP_2_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000403");
  private static final UUID PRESS_SENSOR = UUID.fromString("00000000-0000-7000-8000-000000000202");

  @Autowired private NotifyingParameterQueryRepository repository;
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
    List<NotifyingParameterResponseDto> parameters =
        callAsAdmin(() -> repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA));

    // then
    assertThat(parameters).hasSize(13);
    assertThat(parameters.subList(0, 2))
        .extracting(
            parameter -> parameter.sensorParameter().sensorName(),
            parameter -> parameter.sensorParameter().sensorParameterName())
        .containsExactly(
            tuple("bulk-sensor-1", "Bulk Param"), tuple("bulk-sensor-1", "Bulk Param 2"));
    assertThat(parameters.getLast().sensorParameter().sensorName()).isEqualTo("monteis-002");
  }

  @Test
  @Transactional
  void should_list_a_parameter_without_a_reading_with_an_empty_latest_reading() {
    // given
    callAsAdmin(() -> switchOnEveryParameterOf(SeedData.EXPERIMENT_ALPHA));

    // when
    NotifyingParameterResponseDto bulk =
        callAsAdmin(() -> repository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA))
            .getFirst();

    // then
    assertThat(bulk.sensorParameter().sensorName()).isEqualTo("bulk-sensor-1");
    assertThat(bulk.sensorParameter().dasKey()).isEqualTo("SOL_EXPERTS__BULK-1__BULK-P1");
    assertThat(bulk.unit()).isEqualTo("METER");
    assertThat(bulk.latestReadingTimestamp()).isNull();
    assertThat(bulk.latestReadingValue()).isNull();
    assertThat(bulk.measurementStatus()).isNull();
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
    NotifyingParameterResponseDto temperature =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, TEMP_1_PARAM));

    // then
    assertThat(temperature.sensorParameter().sensorName()).isEqualTo("monteis-001");
    assertThat(temperature.sensorParameter().sensorParameterName()).isEqualTo("Temperature Param");
    assertThat(temperature.sensorParameter().dasKey())
        .isEqualTo("SOL_EXPERTS__TEMP-1__temperature");
    assertThat(temperature.unit()).isEqualTo("KELVIN");
    assertThat(temperature.latestReadingTimestamp()).isEqualTo(newest.value1());
    assertThat(temperature.latestReadingValue()).isEqualTo(newest.value2());
    assertThat(temperature.measurementStatus())
        .isEqualTo(MeasurementStatus.fromDbValue(newest.value3()));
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
    NotifyingParameterResponseDto temperature =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, TEMP_1_PARAM));
    NotifyingParameterResponseDto pressure =
        callAsAdmin(() -> findIn(SeedData.EXPERIMENT_ALPHA, PRESS_PARAM));

    // then
    assertThat(temperature.sensorParameter().sensorActive()).isTrue();
    assertThat(temperature.sensorParameter().sensorParameterActive()).isFalse();
    assertThat(pressure.sensorParameter().sensorActive()).isFalse();
    assertThat(pressure.sensorParameter().sensorParameterActive()).isTrue();
  }

  @Test
  void should_list_the_parameters_for_a_pi_of_the_experiment() {
    // when
    List<NotifyingParameterResponseDto> parameters =
        callAs(
            PrivilegeLevel.EXPERIMENT_PI.authentication(),
            () -> repository.findNotifyingParametersOf(PrivilegeLevel.ASSIGNED_EXPERIMENT));

    // then
    assertThat(parameters)
        .extracting(parameter -> parameter.sensorParameter().sensorParameterId())
        .containsExactly(TEMP_1_PARAM, PRESS_PARAM);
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

  private NotifyingParameterResponseDto findIn(UUID experimentId, UUID sensorParameterId) {
    return repository.findNotifyingParametersOf(experimentId).stream()
        .filter(
            parameter -> parameter.sensorParameter().sensorParameterId().equals(sensorParameterId))
        .findFirst()
        .orElseThrow();
  }

  private static List<UUID> idsOf(List<NotifyingParameterResponseDto> parameters) {
    return parameters.stream()
        .map(parameter -> parameter.sensorParameter().sensorParameterId())
        .toList();
  }
}
