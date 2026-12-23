package ch.swisstopo.monteis.core.modules.sensor.jooq;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAsAdmin;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.EXPERIMENT_SENSOR;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReading.SENSOR_READING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequest;
import ch.swisstopo.monteis.core.infrastructure.query.TextFilterModel;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SeedData;
import ch.swisstopo.monteis.core.modules.measurement.query.MeasurementCsvExportQueryRepository;
import ch.swisstopo.monteis.core.modules.measurement.query.MeasurementQuery;
import ch.swisstopo.monteis.core.modules.notification.query.ParameterAlarmRowQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.ParameterAlarmRowResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.domain.AlarmLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.Formula;
import ch.swisstopo.monteis.core.modules.sensor.domain.RangeLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorParameter;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorType;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Soft delete of sensor parameters (MON-250): a parameter removed through {@code update} stays as
 * a row with {@code deleted_at}, no read path of core returns it or its readings any more, and
 * the pipeline can still write readings with its id. Also covers the foreign key on {@code
 * sensor_reading.sensor_parameter_id}, the base for the hard deletion in MON-265.
 *
 * <p>Not transactional: the readings are written by the role {@code pipeline} on its own
 * connection, which only sees committed rows, so the context is discarded after this class.
 */
@IT
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SensorParameterDeletionIT {

  private static final String SENSOR_NAME = "SoftDelete Sensor";
  private static final String KEPT = "SoftDelete Kept";
  private static final String REMOVED = "SoftDelete Removed";
  private static final String REMOVED_ALIAS = "removed-alias";

  @Autowired private JooqSensorRepository repository;
  @Autowired private JooqSensorParameterRowQueryRepository rowQuery;
  @Autowired private JooqSensorCsvExportQueryRepository sensorCsv;
  @Autowired private MeasurementQuery measurementQuery;
  @Autowired private MeasurementCsvExportQueryRepository measurementCsv;
  @Autowired private ParameterAlarmRowQuery parameterAlarmRowQuery;
  @Autowired private DSLContext dsl;
  @Autowired private PlatformTransactionManager transactionManager;

  @Value("${spring.datasource.url}")
  private String jdbcUrl;

  @Value("${PIPELINE_DB_USER}")
  private String pipelineUser;

  @Value("${PIPELINE_DB_PWD}")
  private String pipelinePwd;

  private UUID sensorId;
  private UUID keptId;
  private UUID removedId;

  @BeforeAll
  void removeOneOfTwoParameters() {
    Sensor sensor =
        new Sensor(
            SENSOR_NAME,
            "soft-delete-sensor",
            Das.SOL_EXPERTS,
            null,
            null,
            new Coordinates(0d, 0d, 0d),
            true,
            null);
    sensor.setParameters(
        new ArrayList<>(List.of(parameter(KEPT, "kept-alias"), parameter(REMOVED, REMOVED_ALIAS))));
    Sensor created = callAsAdmin(() -> repository.create(sensor));
    sensorId = created.getId();
    keptId = idOf(created, KEPT);
    removedId = idOf(created, REMOVED);

    // newer than every seeded reading
    insertReadingAsPipeline(keptId, OffsetDateTime.now().plusMinutes(1));
    insertReadingAsPipeline(removedId, OffsetDateTime.now().plusMinutes(2));

    created.getParameters().removeIf(p -> p.getId().equals(removedId));
    callAsAdmin(() -> repository.update(created));
  }

  @Test
  void should_keep_the_removed_parameter_as_a_row_with_deleted_at() {
    assertThat(deletedAtOf(removedId)).isNotNull();
    assertThat(deletedAtOf(keptId)).isNull();
  }

  @Test
  void should_not_change_deleted_at_or_revive_the_parameter_when_the_sensor_is_saved_again() {
    OffsetDateTime deletedAt = deletedAtOf(removedId);
    Sensor sensor = callAsAdmin(() -> repository.findById(sensorId)).orElseThrow();
    // a stale client still sends the removed parameter along, under its old id
    sensor.getParameters().add(parameterWithId(removedId, "SoftDelete Stale", "stale-alias"));

    Sensor saved = callAsAdmin(() -> repository.update(sensor));

    assertThat(deletedAtOf(removedId)).isEqualTo(deletedAt);
    assertThat(saved.getParameters())
        .isNotEmpty()
        .extracting(SensorParameter::getId)
        .doesNotContain(removedId);
  }

  @Test
  void should_allow_a_new_parameter_with_the_alias_of_the_removed_one() {
    Sensor sensor = callAsAdmin(() -> repository.findById(sensorId)).orElseThrow();
    sensor.getParameters().add(parameter("SoftDelete Successor", REMOVED_ALIAS));

    Sensor saved = callAsAdmin(() -> repository.update(sensor));

    assertThat(saved.getParameters())
        .filteredOn(p -> REMOVED_ALIAS.equals(p.getDasParameterAlias()))
        .singleElement()
        .extracting(SensorParameter::getId)
        .isNotEqualTo(removedId);
  }

  @Test
  void should_hide_the_readings_of_the_removed_parameter_from_core() {
    assertThat(visibleReadingsOf(keptId)).isPositive();
    assertThat(visibleReadingsOf(removedId)).isZero();
    // hidden, not deleted: the readings stay in sensor_reading
    assertThat(
            readAsAdmin(() ->
                dsl.fetchCount(SENSOR_READING, SENSOR_READING.SENSOR_PARAMETER_ID.eq(removedId))))
        .isPositive();
  }

  @Test
  void should_still_accept_readings_of_the_removed_parameter_from_the_pipeline() {
    insertReadingAsPipeline(removedId, OffsetDateTime.now().plusMinutes(3));

    assertThat(visibleReadingsOf(removedId)).isZero();
  }

  @Test
  void should_reject_a_reading_with_an_unknown_parameter_id_and_accept_one_without() {
    assertThatThrownBy(
            () -> insertReadingAsPipeline(UUID.randomUUID(), OffsetDateTime.now().plusMinutes(4)))
        .hasCauseInstanceOf(SQLException.class)
        .cause()
        .extracting(e -> ((SQLException) e).getSQLState())
        .isEqualTo("23503");

    insertReadingAsPipeline(null, OffsetDateTime.now().plusMinutes(5));
  }

  @Test
  void should_not_return_the_removed_parameter_from_the_sensor_repository() {
    assertThat(parameterIds(callAsAdmin(() -> repository.findById(sensorId)).orElseThrow()))
        .contains(keptId)
        .doesNotContain(removedId);
    assertThat(
            callAsAdmin(() -> repository.findPaged(sensorsNamed("name"))).rows().stream()
                .flatMap(s -> parameterIds(s).stream()))
        .contains(keptId)
        .doesNotContain(removedId);
    assertThat(
            callAsAdmin(() -> repository.streamAllSensors().toList()).stream()
                .flatMap(s -> parameterIds(s).stream()))
        .contains(keptId)
        .doesNotContain(removedId);
  }

  @Test
  void should_not_return_the_removed_parameter_from_the_sensor_parameter_rows() {
    assertThat(callAsAdmin(() -> rowQuery.findPaged(sensorsNamed("name"))).rows())
        .extracting(row -> row.parameter().id())
        .contains(keptId)
        .doesNotContain(removedId);
  }

  @Test
  void should_not_write_the_removed_parameter_to_the_sensor_csv() {
    String csv = csvOf(writer -> sensorCsv.streamCsv(sensorsNamed("name"), writer));

    assertThat(csv).contains(KEPT).doesNotContain(REMOVED);
  }

  @Test
  void should_not_return_the_removed_parameter_from_the_measurement_table() {
    assertThat(callAsAdmin(() -> measurementQuery.findPaged(sensorsNamed("sensorName"))).rows())
        .extracting(row -> row.sensorParameterId())
        .contains(keptId)
        .doesNotContain(removedId);
  }

  @Test
  void should_not_write_the_removed_parameter_to_the_measurement_csv() {
    String csv =
        csvOf(
            writer -> measurementCsv.writeCsvUnlessTooManyRows(sensorsNamed("sensorName"), writer));

    assertThat(csv).contains(KEPT).doesNotContain(REMOVED);
  }

  @Test
  void should_not_return_the_removed_parameter_from_the_sensor_detail() {
    assertThat(
            callAsAdmin(() -> measurementQuery.findSensorDetail(sensorId, LocalDate.now()))
                .orElseThrow()
                .parameters())
        .extracting(p -> p.id())
        .contains(keptId)
        .doesNotContain(removedId);
  }

  @Test
  void should_not_return_chart_data_for_the_removed_parameter() {
    OffsetDateTime from = OffsetDateTime.now().minusDays(1);
    OffsetDateTime to = OffsetDateTime.now().plusDays(1);

    assertThat(callAsAdmin(() -> measurementQuery.findChartData(keptId, from, to))).isPresent();
    assertThat(callAsAdmin(() -> measurementQuery.findChartData(removedId, from, to))).isEmpty();
  }

  @Test
  void should_not_return_the_removed_parameter_from_the_notification_overview() {
    // given: the sensor belongs to an experiment and both parameters have notifications on
    readAsAdmin(() -> {
      dsl.insertInto(EXPERIMENT_SENSOR)
          .set(EXPERIMENT_SENSOR.EXPERIMENT_ID, SeedData.EXPERIMENT_ALPHA)
          .set(EXPERIMENT_SENSOR.SENSOR_ID, sensorId)
          .onConflictDoNothing()
          .execute();
      return dsl.update(SENSOR_PARAMETER)
          .set(SENSOR_PARAMETER.NOTIFICATION_ACTIVE, true)
          .where(SENSOR_PARAMETER.ID.in(keptId, removedId))
          .execute();
    });

    // when
    List<ParameterAlarmRowResponseDto> parameters =
        callAsAdmin(
            () -> parameterAlarmRowQuery.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA));

    // then
    assertThat(parameters)
        .extracting(row -> row.parameter().id())
        .contains(keptId)
        .doesNotContain(removedId);
  }

  private static SensorParameter parameter(String name, String alias) {
    return parameterWithId(null, name, alias);
  }

  private static SensorParameter parameterWithId(UUID id, String name, String alias) {
    Formula formula = new Formula();
    formula.setExpression("x");
    return new SensorParameter(
        id,
        name,
        alias,
        new SensorType(null, "Other", null),
        Unit.METER,
        formula,
        new AlarmLimits(0.0, 100.0),
        new RangeLimits(-1000.0, 1000.0),
        false,
        null,
        null,
        false,
        null,
        true,
        null);
  }

  private static UUID idOf(Sensor sensor, String parameterName) {
    return sensor.getParameters().stream()
        .filter(p -> parameterName.equals(p.getName()))
        .findFirst()
        .orElseThrow()
        .getId();
  }

  private static List<UUID> parameterIds(Sensor sensor) {
    return sensor.getParameters().stream().map(SensorParameter::getId).toList();
  }

  private static PagedRequest sensorsNamed(String sensorNameColumn) {
    return new PagedRequest(
        0,
        100,
        List.of(),
        Map.of(sensorNameColumn, new TextFilterModel("equals", SENSOR_NAME, null)));
  }

  /** Direct reads need a transaction, so the row-level security context is set for them. */
  private <T> T readAsAdmin(Supplier<T> query) {
    return callAsAdmin(() -> new TransactionTemplate(transactionManager).execute(_ -> query.get()));
  }

  private OffsetDateTime deletedAtOf(UUID parameterId) {
    return readAsAdmin(() ->
        dsl.select(SENSOR_PARAMETER.DELETED_AT)
            .from(SENSOR_PARAMETER)
            .where(SENSOR_PARAMETER.ID.eq(parameterId))
            .fetchSingle(SENSOR_PARAMETER.DELETED_AT));
  }

  /**
   * The readings core can see: only through a parameter that is not soft-deleted (see "Sensor
   * readings: read access" in db/schema/V1__baseline.sql).
   */
  private int visibleReadingsOf(UUID parameterId) {
    return readAsAdmin(() ->
        dsl.fetchCount(
            dsl.select(SENSOR_READING.TIMESTAMP)
                .from(SENSOR_PARAMETER)
                .join(SENSOR_READING)
                .on(SENSOR_READING.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
                .where(SENSOR_PARAMETER.ID.eq(parameterId))
                .and(SENSOR_PARAMETER.DELETED_AT.isNull())));
  }

  private void insertReadingAsPipeline(UUID parameterId, OffsetDateTime timestamp) {
    try (Connection connection = DriverManager.getConnection(jdbcUrl, pipelineUser, pipelinePwd);
        PreparedStatement insert =
            connection.prepareStatement(
                """
                INSERT INTO sensor_reading
                    ("timestamp", das_key, raw_value, norm_value, sensor_parameter_id)
                VALUES (?, ?, 1.0, 1.0, ?)
                """)) {
      insert.setTimestamp(1, Timestamp.from(timestamp.toInstant()));
      insert.setString(2, "soft-delete-" + UUID.randomUUID());
      insert.setObject(3, parameterId);
      insert.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("Could not insert a reading as role pipeline", e);
    }
  }

  private static String csvOf(CsvExport export) {
    StringWriter writer = new StringWriter();
    callAsAdmin(() -> {
      try {
        export.writeTo(writer);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      return null;
    });
    return writer.toString();
  }

  @FunctionalInterface
  private interface CsvExport {
    void writeTo(StringWriter writer) throws IOException;
  }
}
