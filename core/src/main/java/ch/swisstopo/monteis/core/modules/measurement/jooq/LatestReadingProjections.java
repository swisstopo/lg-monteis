package ch.swisstopo.monteis.core.modules.measurement.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReading.SENSOR_READING;
import static org.jooq.impl.DSL.lateral;
import static org.jooq.impl.DSL.select;

import java.time.OffsetDateTime;
import java.util.Objects;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;

public final class LatestReadingProjections {

  // correlated per sensor_parameter: join once per query, so DAS_KEY and a sort/filter on "dasKey"
  // hit the same lateral alias. Correlated to SENSOR_PARAMETER.ID, so it reads only readings of
  // parameters the caller can see (RLS on sensor_parameter): the query it joins must select from
  // SENSOR_PARAMETER and filter DELETED_AT (see "Sensor readings: read access" in
  // db/schema/V1__baseline.sql)
  public static final Table<?> LATEST_READINGS =
      lateral(
              select(
                      SENSOR_READING.TIMESTAMP,
                      SENSOR_READING.NORM_VALUE,
                      SENSOR_READING.RAW_VALUE,
                      SENSOR_READING.DAS_KEY,
                      SENSOR_READING.STATUS)
                  .from(SENSOR_READING)
                  .where(SENSOR_READING.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
                  .orderBy(SENSOR_READING.TIMESTAMP.desc())
                  .limit(1))
          .as("latest_readings");

  // Prefers the das_key actually stored on the latest reading - readings keep the key that was
  // valid when they were ingested even if the sensor/parameter alias is later remapped (see
  // db/schema/V1__baseline.sql) - falling back to composing it from current metadata (mirrors
  // ch.swisstopo.monteis.contracts.DasKey.compose) for a parameter with no readings yet.
  // unaliased: inside a nested row() jOOQ renders an aliased field as its alias only, which
  // Postgres resolves to latest_readings.das_key and so drops the fallback
  public static final Field<String> DAS_KEY_VALUE =
      DSL.coalesce(
          LATEST_READINGS.field(SENSOR_READING.DAS_KEY),
          DSL.concat(
              SENSORS.DAS,
              DSL.inline("__"),
              SENSORS.DAS_SENSOR_ALIAS,
              DSL.inline("__"),
              SENSOR_PARAMETER.DAS_PARAMETER_ALIAS));

  // top-level select fields only: in row(), where and orderBy use DAS_KEY_VALUE
  public static final Field<String> DAS_KEY = DAS_KEY_VALUE.as("das_key");

  // The newest reading is older than the parameter's timeout (in seconds). The timestamp
  // stays alone on the left, so a WHERE on this condition can still use an index on it.
  public static final Condition IS_TIMED_OUT =
      Objects.requireNonNull(LATEST_READINGS.field(SENSOR_READING.TIMESTAMP))
          .lt(
              DSL.field(
                  "now() - make_interval(secs => {0})",
                  OffsetDateTime.class, SENSOR_PARAMETER.TIMEOUT));

  // IS_TIMED_OUT as a selectable column.
  public static final Field<Boolean> TIMED_OUT =
      DSL.when(IS_TIMED_OUT, true).otherwise(false).as("timed_out");

  private LatestReadingProjections() {}
}
