package ch.swisstopo.monteis.core.modules.sensor.service;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAsAdmin;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.EXPERIMENT_SENSOR;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static org.assertj.core.api.Assertions.assertThat;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration;
import ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.FulcrumStub;
import ch.swisstopo.monteis.core.itconfig.FulcrumStubConfiguration.QueryFailure;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// not @Transactional: the service commits like in production
@IT
@Import(FulcrumStubConfiguration.class)
@TestPropertySource(properties = "monteis.fulcrum.enabled=true")
class SensorServiceFulcrumIT {

  private static final Coordinates FROM_THE_DIALOG = new Coordinates(2579321.5, 1247865.25, 512.0);
  private static final OffsetDateTime EARLIER_REFRESH = OffsetDateTime.parse("2026-01-01T00:00Z");

  @Autowired private SensorService service;
  @Autowired private SensorRepository repository;
  @Autowired private FulcrumStub fulcrum;
  @Autowired private DSLContext dsl;
  @Autowired private PlatformTransactionManager transactionManager;

  private final List<UUID> createdSensorIds = new ArrayList<>();

  // Fulcrum down: a save that still asked it would fail
  @BeforeEach
  void makeFulcrumUnreachable() {
    fulcrum.failQueriesWith(QueryFailure.UNREACHABLE);
  }

  @AfterEach
  void removeTheSensors() {
    fulcrum.resetQueries();
    inTransactionAsAdmin(() -> {
      dsl.deleteFrom(EXPERIMENT_SENSOR)
          .where(EXPERIMENT_SENSOR.SENSOR_ID.in(createdSensorIds))
          .execute();
      return dsl.deleteFrom(SENSORS).where(SENSORS.ID.in(createdSensorIds)).execute();
    });
  }

  @Test
  void should_store_name_and_coordinates_as_sent_and_set_the_last_fulcrum_refresh_on_create() {
    // given
    Sensor sensor = newSensor(UUID.randomUUID());
    sensor.setLastFulcrumRefreshAt(EARLIER_REFRESH);
    OffsetDateTime beforeSave = OffsetDateTime.now();

    // when
    UUID sensorId = create(sensor);

    // then
    Sensor stored = storedSensor(sensorId);
    assertThat(stored.getName()).isEqualTo("Name from the dialog");
    assertThat(stored.getCoordinates()).isEqualTo(FROM_THE_DIALOG);
    assertThat(stored.getLastFulcrumRefreshAt()).isAfterOrEqualTo(beforeSave);
  }

  @Test
  void should_create_a_sensor_without_fulcrum_id_without_last_fulcrum_refresh() {
    // given
    Sensor sensor = newSensor(null);
    sensor.setLastFulcrumRefreshAt(EARLIER_REFRESH);

    // when
    UUID sensorId = create(sensor);

    // then
    assertThat(storedSensor(sensorId).getLastFulcrumRefreshAt()).isNull();
  }

  @Test
  void should_set_the_last_fulcrum_refresh_when_the_fulcrum_id_changes() {
    // given
    UUID sensorId = createWithEarlierRefresh(UUID.randomUUID());
    Sensor sensor = storedSensor(sensorId);
    sensor.setFulcrumId(UUID.randomUUID());
    OffsetDateTime beforeSave = OffsetDateTime.now();

    // when
    update(sensor);

    // then
    assertThat(storedSensor(sensorId).getLastFulcrumRefreshAt()).isAfterOrEqualTo(beforeSave);
  }

  @Test
  void should_set_the_last_fulcrum_refresh_when_a_fulcrum_id_is_added() {
    // given
    UUID sensorId = create(newSensor(null));
    Sensor sensor = storedSensor(sensorId);
    sensor.setFulcrumId(UUID.randomUUID());
    OffsetDateTime beforeSave = OffsetDateTime.now();

    // when
    update(sensor);

    // then
    assertThat(storedSensor(sensorId).getLastFulcrumRefreshAt()).isAfterOrEqualTo(beforeSave);
  }

  @Test
  void should_keep_the_last_fulcrum_refresh_when_the_fulcrum_id_stays() {
    // given
    UUID sensorId = createWithEarlierRefresh(UUID.randomUUID());
    Sensor sensor = storedSensor(sensorId);
    sensor.setComment("only the comment changed");
    sensor.setLastFulcrumRefreshAt(OffsetDateTime.now());

    // when
    update(sensor);

    // then
    Sensor stored = storedSensor(sensorId);
    assertThat(stored.getComment()).isEqualTo("only the comment changed");
    assertThat(stored.getLastFulcrumRefreshAt()).isAtSameInstantAs(EARLIER_REFRESH);
  }

  @Test
  void should_clear_the_last_fulcrum_refresh_when_the_fulcrum_id_is_removed() {
    // given
    UUID sensorId = createWithEarlierRefresh(UUID.randomUUID());
    Sensor sensor = storedSensor(sensorId);
    sensor.setFulcrumId(null);
    sensor.setName("Typed by hand");

    // when
    update(sensor);

    // then
    Sensor stored = storedSensor(sensorId);
    assertThat(stored.getName()).isEqualTo("Typed by hand");
    assertThat(stored.getLastFulcrumRefreshAt()).isNull();
  }

  private Sensor newSensor(@Nullable UUID fulcrumId) {
    String alias = "SAVE-IT-" + UUID.randomUUID().toString().substring(0, 8);
    return new Sensor(
        "Name from the dialog",
        alias,
        Das.SOL_EXPERTS,
        fulcrumId,
        null,
        FROM_THE_DIALOG,
        true,
        null);
  }

  private UUID create(Sensor sensor) {
    UUID id = callAsAdmin(() -> service.createSensor(sensor)).getId();
    createdSensorIds.add(id);
    return id;
  }

  // a refresh long ago, as the refresh would have stored it
  private UUID createWithEarlierRefresh(UUID fulcrumId) {
    UUID sensorId = create(newSensor(fulcrumId));
    inTransactionAsAdmin(() ->
        dsl.update(SENSORS)
            .set(SENSORS.LAST_FULCRUM_REFRESH_AT, EARLIER_REFRESH)
            .where(SENSORS.ID.eq(sensorId))
            .execute());
    return sensorId;
  }

  private void update(Sensor sensor) {
    callAsAdmin(() -> service.updateSensor(sensor));
  }

  private Sensor storedSensor(UUID sensorId) {
    return callAsAdmin(() -> repository.findById(sensorId)).orElseThrow();
  }

  // RLS fails closed outside a transaction and would hide every row
  private <T> T inTransactionAsAdmin(Supplier<T> statement) {
    return callAsAdmin(
        () -> new TransactionTemplate(transactionManager).execute(status -> statement.get()));
  }
}
