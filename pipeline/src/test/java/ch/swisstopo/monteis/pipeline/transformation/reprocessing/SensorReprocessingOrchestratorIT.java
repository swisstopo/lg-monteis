package ch.swisstopo.monteis.pipeline.transformation.reprocessing;

import static org.assertj.core.api.Assertions.assertThat;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.contracts.DasKey;
import ch.swisstopo.monteis.contracts.SensorParameterConfig;
import ch.swisstopo.monteis.pipeline.ITConfiguration.IT;
import ch.swisstopo.monteis.pipeline.ITConfiguration.SensorParameterFixture;
import ch.swisstopo.monteis.pipeline.jooq.generated.Tables;
import ch.swisstopo.monteis.pipeline.jooq.generated.tables.records.SensorReadingRecord;
import ch.swisstopo.monteis.pipeline.transformation.processing.cache.ActiveSensorConfig;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The DAS key identifies a series of readings, not the sensor parameter id: when a parameter is
 * removed (soft-deleted in core, MON-250) and a new one is created under the same DAS key, the
 * config of the new parameter makes the reprocessing take over every reading stored under that key,
 * recomputed with the new formula. See the ADR "Eine Datenbank für Metadaten und Zeitreihen" in
 * arc42 chapter 9, consequence "Soft-Delete".
 */
@IT
class SensorReprocessingOrchestratorIT {

  private static final String DAS_SENSOR_ALIAS = "reprocessing-it";
  private static final String DAS_PARAMETER_ALIAS = "temperature";
  private static final String DAS_KEY =
      DasKey.compose(Das.SOL_EXPERTS, DAS_SENSOR_ALIAS, DAS_PARAMETER_ALIAS);

  @Autowired SensorReprocessingOrchestrator orchestrator;

  @Autowired DSLContext ctx;

  @Autowired SensorParameterFixture parameters;

  @BeforeEach
  void cleanup() {
    ctx.deleteFrom(Tables.SENSOR_READING).execute();
  }

  @Test
  void should_hand_every_reading_of_the_das_key_to_the_parameter_that_takes_it_over() {
    // given: readings of a removed parameter, one written before its config was known, and one of
    // another DAS key
    UUID removedParameterId = parameters.create();
    UUID successorId = parameters.create();
    OffsetDateTime baseTime = OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
    insertReading(DAS_KEY, removedParameterId, 10.0, baseTime.minusMinutes(3));
    insertReading(DAS_KEY, removedParameterId, 20.0, baseTime.minusMinutes(2));
    insertReading(DAS_KEY, null, 30.0, baseTime.minusMinutes(1));
    insertReading("other-key", removedParameterId, 40.0, baseTime);

    // when: the config of the new parameter under the same DAS key arrives (version 1, like every
    // new parameter)
    orchestrator.checkAndReprocessHistoricalData(
        new ActiveSensorConfig(
            new SensorParameterConfig(
                Das.SOL_EXPERTS,
                DAS_SENSOR_ALIAS,
                DAS_PARAMETER_ALIAS,
                successorId,
                "x + 1",
                100.0,
                0.0,
                1)));

    // then: the whole history of the key belongs to the new parameter, with its formula applied
    List<SensorReadingRecord> ofDasKey =
        ctx.selectFrom(Tables.SENSOR_READING)
            .where(Tables.SENSOR_READING.DAS_KEY.eq(DAS_KEY))
            .orderBy(Tables.SENSOR_READING.TIMESTAMP.asc())
            .fetch();
    assertThat(ofDasKey)
        .extracting(SensorReadingRecord::getSensorParameterId)
        .containsExactly(successorId, successorId, successorId);
    assertThat(ofDasKey)
        .extracting(SensorReadingRecord::getNormValue)
        .containsExactly(11.0, 21.0, 31.0);

    // and: readings of other DAS keys keep their parameter
    assertThat(
            ctx.selectFrom(Tables.SENSOR_READING)
                .where(Tables.SENSOR_READING.DAS_KEY.eq("other-key"))
                .fetchSingle()
                .getSensorParameterId())
        .isEqualTo(removedParameterId);
  }

  private void insertReading(
      String dasKey, UUID sensorParameterId, double rawValue, OffsetDateTime timestamp) {
    ctx.insertInto(Tables.SENSOR_READING)
        .set(Tables.SENSOR_READING.TIMESTAMP, timestamp)
        .set(Tables.SENSOR_READING.DAS_KEY, dasKey)
        .set(Tables.SENSOR_READING.SENSOR_PARAMETER_ID, sensorParameterId)
        .set(Tables.SENSOR_READING.RAW_VALUE, rawValue)
        .set(Tables.SENSOR_READING.NORM_VALUE, rawValue)
        .set(Tables.SENSOR_READING.VERSION, (short) 1)
        .execute();
  }
}
