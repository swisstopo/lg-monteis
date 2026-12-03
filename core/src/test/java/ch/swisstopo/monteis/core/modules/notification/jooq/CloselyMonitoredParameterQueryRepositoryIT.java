package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAsAdmin;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured.SENSOR_READING_SECURED;
import static org.assertj.core.api.Assertions.assertThat;

import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.CloselyMonitoredParameterResponseDto;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

// seed: Closely monitored only TEMP-1 (401, main Alpha); PRESS-1&2 (402, main Alpha) is
// Notification active and linked to Alpha and Beta; ADMIN (405) has readings, no main experiment;
// bulk sensors have no readings
@IT
class CloselyMonitoredParameterQueryRepositoryIT {

  private static final UUID TEMP_1_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000401");
  private static final UUID PRESS_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000402");
  private static final UUID ADMIN_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000405");
  private static final String ALPHA_NAME = "Mont Terri Alpha";

  @Autowired private CloselyMonitoredParameterQueryRepository repository;
  @Autowired private DSLContext dsl;

  @Test
  void should_list_only_the_closely_monitored_parameters() {
    // when
    List<UUID> ids = callAsAdmin(() -> idsOf(repository.findCloselyMonitoredParameters()));

    // then
    assertThat(ids).containsExactly(TEMP_1_PARAM);
  }

  @Test
  void should_carry_the_main_experiment_and_the_latest_reading() {
    // given
    OffsetDateTime newest =
        callAsAdmin(() ->
            dsl.select(SENSOR_READING_SECURED.TIMESTAMP)
                .from(SENSOR_READING_SECURED)
                .where(SENSOR_READING_SECURED.SENSOR_PARAMETER_ID.eq(TEMP_1_PARAM))
                .orderBy(SENSOR_READING_SECURED.TIMESTAMP.desc())
                .limit(1)
                .fetchSingle(SENSOR_READING_SECURED.TIMESTAMP));

    // when
    CloselyMonitoredParameterResponseDto temperature = callAsAdmin(() -> find(TEMP_1_PARAM));

    // then
    assertThat(temperature.sensorName()).isEqualTo("monteis-001");
    assertThat(temperature.sensorParameterName()).isEqualTo("Temperature Param");
    assertThat(temperature.dasKey()).isEqualTo("SOL_EXPERTS__TEMP-1__temperature");
    assertThat(temperature.latestReadingTimestamp()).isNotNull().isEqualTo(newest);
    assertThat(temperature.sensorActive()).isTrue();
    assertThat(temperature.sensorParameterActive()).isTrue();
    assertThat(temperature.mainExperimentName()).isEqualTo(ALPHA_NAME);
  }

  @Test
  @Transactional
  void should_list_a_parameter_linked_to_several_experiments_once() {
    // given
    callAsAdmin(() -> markCloselyMonitored(PRESS_PARAM));

    // when
    List<UUID> ids = callAsAdmin(() -> idsOf(repository.findCloselyMonitoredParameters()));

    // then
    assertThat(ids).containsExactly(TEMP_1_PARAM, PRESS_PARAM);
  }

  @Test
  @Transactional
  void should_leave_the_main_experiment_empty_for_a_sensor_without_one() {
    // given
    callAsAdmin(() -> markCloselyMonitored(ADMIN_PARAM));

    // when
    CloselyMonitoredParameterResponseDto admin = callAsAdmin(() -> find(ADMIN_PARAM));

    // then
    assertThat(admin.sensorName()).isEqualTo("ADMIN");
    assertThat(admin.mainExperimentName()).isNull();
    assertThat(admin.latestReadingTimestamp()).isNotNull();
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
    callAsAdmin(() -> markCloselyMonitored(bulkParam));

    // when
    CloselyMonitoredParameterResponseDto bulk = callAsAdmin(() -> find(bulkParam));

    // then
    assertThat(bulk.dasKey()).isEqualTo("SOL_EXPERTS__BULK-2__BULK-P1");
    assertThat(bulk.latestReadingTimestamp()).isNull();
    assertThat(bulk.mainExperimentName()).isEqualTo(ALPHA_NAME);
  }

  @Test
  @Transactional
  void should_list_an_inactive_parameter_with_its_active_flag() {
    // given
    callAsAdmin(() ->
        dsl.update(SENSOR_PARAMETER)
            .set(SENSOR_PARAMETER.ACTIVE, false)
            .where(SENSOR_PARAMETER.ID.eq(TEMP_1_PARAM))
            .execute());

    // when
    CloselyMonitoredParameterResponseDto temperature = callAsAdmin(() -> find(TEMP_1_PARAM));

    // then
    assertThat(temperature.sensorActive()).isTrue();
    assertThat(temperature.sensorParameterActive()).isFalse();
  }

  // the check constraint needs special alarm limits on a Closely monitored parameter
  private int markCloselyMonitored(UUID sensorParameterId) {
    return dsl.update(SENSOR_PARAMETER)
        .set(SENSOR_PARAMETER.CLOSELY_MONITORED, true)
        .set(SENSOR_PARAMETER.LOWER_SPECIAL_ALARM_LIMIT, -10.0)
        .set(SENSOR_PARAMETER.UPPER_SPECIAL_ALARM_LIMIT, 10.0)
        .where(SENSOR_PARAMETER.ID.eq(sensorParameterId))
        .execute();
  }

  private CloselyMonitoredParameterResponseDto find(UUID sensorParameterId) {
    return repository.findCloselyMonitoredParameters().stream()
        .filter(parameter -> parameter.sensorParameterId().equals(sensorParameterId))
        .findFirst()
        .orElseThrow();
  }

  private static List<UUID> idsOf(List<CloselyMonitoredParameterResponseDto> parameters) {
    return parameters.stream()
        .map(CloselyMonitoredParameterResponseDto::sensorParameterId)
        .toList();
  }
}
