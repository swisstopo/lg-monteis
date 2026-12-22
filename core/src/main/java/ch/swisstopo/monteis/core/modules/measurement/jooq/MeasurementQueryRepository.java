package ch.swisstopo.monteis.core.modules.measurement.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.*;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReading.SENSOR_READING;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.DAS_KEY;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.LATEST_READINGS;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.TIMED_OUT;
import static org.jooq.Records.mapping;
import static org.jooq.impl.DSL.*;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.infrastructure.jooq.PagedRequestJooqTranslator;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequest;
import ch.swisstopo.monteis.core.infrastructure.query.PagedResult;
import ch.swisstopo.monteis.core.modules.experiment.jooq.ExperimentRecordProjections;
import ch.swisstopo.monteis.core.modules.measurement.query.MeasurementQuery;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.nested.ChartPointDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.ChartDataResponseDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.MeasurementResponseDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.SensorDetailResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.AlarmLimitsDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.CoordinatesDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.RangeLimitsDto;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.SortField;
import org.jooq.Table;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class MeasurementQueryRepository implements MeasurementQuery {

  private final DSLContext dsl;
  private final Clock clock;

  private static final Table<?> BASE_TABLE =
      SENSORS
          .join(SENSOR_PARAMETER)
          .on(SENSOR_PARAMETER.SENSOR_ID.eq(SENSORS.ID))
          // soft-deleted parameters are never shown
          .and(SENSOR_PARAMETER.DELETED_AT.isNull())
          .leftJoin(EXPERIMENTS)
          .on(SENSORS.MAIN_EXPERIMENT.eq(EXPERIMENTS.ID))
          .leftJoin(SENSOR_TYPES)
          .on(SENSOR_PARAMETER.TYPE_ID.eq(SENSOR_TYPES.ID));

  static final Table<?> JOINED_FROM = BASE_TABLE.leftJoin(LATEST_READINGS).on(trueCondition());

  static final Map<String, Field<?>> MEASUREMENT_COLUMNS_BY_COL_ID =
      Map.ofEntries(
          Map.entry("sensorParameterId", SENSOR_PARAMETER.ID),
          Map.entry("dasKey", DAS_KEY),
          Map.entry("experimentName", EXPERIMENTS.NAME),
          Map.entry("experimentAbbreviation", EXPERIMENTS.ABBREVIATION),
          Map.entry("sensorParameterName", SENSOR_PARAMETER.NAME),
          Map.entry("sensorName", SENSORS.NAME),
          Map.entry(
              "newestMeasurement",
              Objects.requireNonNull(LATEST_READINGS.field(SENSOR_READING.TIMESTAMP))),
          Map.entry(
              "measureValue",
              Objects.requireNonNull(LATEST_READINGS.field(SENSOR_READING.NORM_VALUE))),
          Map.entry("unit", SENSOR_PARAMETER.UNIT),
          Map.entry("sensorType", SENSOR_TYPES.NAME),
          Map.entry("coordinates.x", SENSORS.X),
          Map.entry("coordinates.y", SENSORS.Y),
          Map.entry("coordinates.z", SENSORS.Z),
          Map.entry("alarmLimits.lower", SENSOR_PARAMETER.LOWER_ALARM_LIMIT),
          Map.entry("alarmLimits.upper", SENSOR_PARAMETER.UPPER_ALARM_LIMIT),
          Map.entry("notificationActive", SENSOR_PARAMETER.NOTIFICATION_ACTIVE),
          Map.entry("timeout", SENSOR_PARAMETER.TIMEOUT),
          Map.entry("rangeLimits.lower", SENSOR_PARAMETER.LOWER_RANGE_LIMIT),
          Map.entry("rangeLimits.upper", SENSOR_PARAMETER.UPPER_RANGE_LIMIT),
          Map.entry("active", SENSORS.ACTIVE),
          Map.entry("comment", SENSORS.COMMENT));

  // Fixed bucket origin: buckets stay aligned to the same instants whatever range is requested, so
  // panning or zooming never shifts a bucket's boundaries (and thus its average). It is the
  // default origin of TimescaleDB's time_bucket, so a continuous aggregate uses the same grid.
  private static final OffsetDateTime BUCKET_ORIGIN = OffsetDateTime.parse("2000-01-03T00:00:00Z");

  // The trend is a ~28px-high table sparkline: hourly averages give ~96 points per row instead of
  // every raw reading (~1150 at a 5-minute rate).
  static final Duration TREND_RANGE = Duration.ofDays(4);
  static final Duration TREND_BUCKET = Duration.ofHours(1);

  // the default sort (sensor id) and most column sorts tie across the parameters of one sensor,
  // the parameter id orders those the same way on every query, so pages neither skip nor repeat
  static List<SortField<?>> withStableTiebreaker(Collection<SortField<?>> sortFields) {
    List<SortField<?>> withTiebreaker = new ArrayList<>(sortFields);
    withTiebreaker.add(SENSOR_PARAMETER.ID.asc());
    return withTiebreaker;
  }

  public MeasurementQueryRepository(DSLContext dsl, Clock clock) {
    this.dsl = dsl;
    this.clock = clock;
  }

  @Override
  public Optional<SensorDetailResponseDto> findSensorDetail(UUID id, LocalDate today) {
    Result<Record> rows =
        dsl.select(SENSORS.fields())
            .select(EXPERIMENTS.fields())
            .select(ExperimentRecordProjections.SENSOR_COUNT)
            .select(ExperimentRecordProjections.ORGANISATION_IDS)
            .select(SENSOR_PARAMETER.fields())
            .select(FORMULAS.fields())
            .select(SENSOR_TYPES.fields())
            .select(LATEST_READINGS.fields())
            .from(SENSORS)
            .leftJoin(EXPERIMENTS)
            .on(SENSORS.MAIN_EXPERIMENT.eq(EXPERIMENTS.ID))
            .leftJoin(SENSOR_PARAMETER)
            .on(SENSOR_PARAMETER.SENSOR_ID.eq(SENSORS.ID))
            // soft-deleted parameters are never shown; in the join so a sensor without any stays
            .and(SENSOR_PARAMETER.DELETED_AT.isNull())
            .leftJoin(FORMULAS)
            .on(SENSOR_PARAMETER.FORMULA_ID.eq(FORMULAS.ID))
            .leftJoin(SENSOR_TYPES)
            .on(SENSOR_PARAMETER.TYPE_ID.eq(SENSOR_TYPES.ID))
            .leftJoin(LATEST_READINGS)
            .on(trueCondition())
            .where(SENSORS.ID.eq(id))
            .orderBy(SENSOR_PARAMETER.ID.asc())
            .fetch();

    return SensorDetailProjection.toSensorDetail(rows, today);
  }

  @Override
  public Optional<ChartDataResponseDto> findChartData(
      UUID id, OffsetDateTime from, OffsetDateTime to) {
    // readings only through the parameter: RLS on sensor_parameter decides what the caller sees
    // (see "Sensor readings: read access" in db/schema/V1__baseline.sql)
    return findChartData(
        id,
        () ->
            dsl.select(SENSOR_READING.TIMESTAMP, SENSOR_READING.NORM_VALUE)
                .from(SENSOR_PARAMETER)
                .join(SENSOR_READING)
                .on(SENSOR_READING.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
                .where(SENSOR_PARAMETER.ID.eq(id))
                .and(SENSOR_PARAMETER.DELETED_AT.isNull())
                .and(SENSOR_READING.TIMESTAMP.between(from, to))
                .orderBy(SENSOR_READING.TIMESTAMP.asc())
                .fetch(mapping(ChartPointDto::new)));
  }

  // Bucket width and origin are INLINED: identical literal expressions are what lets PostgreSQL
  // match the SELECT's bucket against the GROUP BY.
  private static Field<OffsetDateTime> bucketStart(Duration bucket) {
    return field(
        "date_bin(cast({0} as interval), {1}, {2})",
        SENSOR_READING.TIMESTAMP.getDataType(),
        inline(bucket.toString()),
        SENSOR_READING.TIMESTAMP,
        inline(BUCKET_ORIGIN));
  }

  private static Field<Double> averageNormValue() {
    return avg(SENSOR_READING.NORM_VALUE).coerce(Double.class);
  }

  // Start of the bucket that contains the instant, on the same grid as bucketStart(). Buckets are
  // whole seconds wide.
  static OffsetDateTime bucketFloor(OffsetDateTime instant, Duration bucket) {
    long width = bucket.getSeconds();
    long sinceOrigin = Duration.between(BUCKET_ORIGIN, instant).getSeconds();
    return BUCKET_ORIGIN.plusSeconds(Math.floorDiv(sinceOrigin, width) * width);
  }

  // The instant itself when it is a bucket boundary, else the start of the next bucket.
  static OffsetDateTime bucketCeil(OffsetDateTime instant, Duration bucket) {
    OffsetDateTime floor = bucketFloor(instant, bucket);
    return floor.isEqual(instant) ? floor : floor.plus(bucket);
  }

  // The range is widened to whole buckets and read half-open, so the first and the last bucket
  // average all of their readings, as every bucket in between, and a reading exactly on the end
  // boundary does not open a bucket of its own.
  @Override
  public Optional<ChartDataResponseDto> findBucketedChartData(
      UUID id, OffsetDateTime from, OffsetDateTime to, Duration bucket) {
    Field<OffsetDateTime> bucketStart = bucketStart(bucket);
    Field<Double> average = averageNormValue();
    OffsetDateTime fromBucket = bucketFloor(from, bucket);
    OffsetDateTime toBucket = bucketCeil(to, bucket);

    // readings only through the parameter, as in findChartData
    return findChartData(
        id,
        () ->
            dsl.select(bucketStart, average)
                .from(SENSOR_PARAMETER)
                .join(SENSOR_READING)
                .on(SENSOR_READING.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
                .where(SENSOR_PARAMETER.ID.eq(id))
                .and(SENSOR_PARAMETER.DELETED_AT.isNull())
                .and(SENSOR_READING.TIMESTAMP.ge(fromBucket))
                .and(SENSOR_READING.TIMESTAMP.lt(toBucket))
                .groupBy(bucketStart)
                .orderBy(bucketStart.asc())
                .fetch(mapping(ChartPointDto::new)));
  }

  private Optional<ChartDataResponseDto> findChartData(
      UUID id, Supplier<List<ChartPointDto>> pointsQuery) {

    // the das_key of the newest reading comes with the parameter: LATEST_READINGS is correlated to
    // the parameter row, so it is read only for a parameter the caller can see
    Field<String> latestDasKey = LATEST_READINGS.field(SENSOR_READING.DAS_KEY);
    var parameterInfo =
        dsl.select(
                SENSOR_PARAMETER.ID,
                SENSOR_PARAMETER.NAME,
                SENSOR_PARAMETER.DAS_PARAMETER_ALIAS,
                SENSOR_PARAMETER.UNIT,
                SENSORS.NAME,
                latestDasKey)
            .from(SENSOR_PARAMETER)
            .join(SENSORS)
            .on(SENSOR_PARAMETER.SENSOR_ID.eq(SENSORS.ID))
            .leftJoin(LATEST_READINGS)
            .on(trueCondition())
            .where(SENSOR_PARAMETER.ID.eq(id))
            .and(SENSOR_PARAMETER.DELETED_AT.isNull())
            .fetchOne();

    if (parameterInfo == null) {
      return Optional.empty();
    }

    List<ChartPointDto> points = pointsQuery.get();

    String combinedName =
        parameterInfo.get(SENSORS.NAME) + " - " + parameterInfo.get(SENSOR_PARAMETER.NAME);

    String dasKey =
        Optional.ofNullable(parameterInfo.get(latestDasKey))
            .orElseGet(() -> parameterInfo.get(SENSOR_PARAMETER.DAS_PARAMETER_ALIAS));

    return Optional.of(
        new ChartDataResponseDto(
            parameterInfo.get(SENSOR_PARAMETER.ID),
            dasKey,
            combinedName,
            parameterInfo.get(SENSOR_PARAMETER.UNIT),
            points));
  }

  @Override
  @Transactional(readOnly = true)
  public PagedResult<MeasurementResponseDto> findPaged(PagedRequest request) {

    var criteria =
        PagedRequestJooqTranslator.translate(
            request, MEASUREMENT_COLUMNS_BY_COL_ID, SENSOR_PARAMETER.SENSOR_ID.asc());

    List<MeasurementRow> rows =
        dsl.select(
                SENSOR_PARAMETER.ID,
                DAS_KEY,
                EXPERIMENTS.NAME,
                EXPERIMENTS.ABBREVIATION,
                SENSORS.NAME,
                SENSOR_PARAMETER.NAME,
                LATEST_READINGS.field(SENSOR_READING.TIMESTAMP),
                LATEST_READINGS.field(SENSOR_READING.NORM_VALUE),
                LATEST_READINGS.field(SENSOR_READING.STATUS),
                SENSOR_PARAMETER.UNIT,
                SENSOR_TYPES.NAME,
                SENSORS.X,
                SENSORS.Y,
                SENSORS.Z,
                SENSOR_PARAMETER.LOWER_ALARM_LIMIT,
                SENSOR_PARAMETER.UPPER_ALARM_LIMIT,
                SENSOR_PARAMETER.NOTIFICATION_ACTIVE,
                SENSOR_PARAMETER.TIMEOUT,
                SENSOR_PARAMETER.LOWER_RANGE_LIMIT,
                SENSOR_PARAMETER.UPPER_RANGE_LIMIT,
                TIMED_OUT,
                SENSORS.ACTIVE,
                SENSORS.COMMENT)
            .from(JOINED_FROM)
            .where(criteria.condition())
            .orderBy(withStableTiebreaker(criteria.sortFields()))
            .limit(request.limit())
            .offset(request.offset())
            .fetch(MeasurementQueryRepository::toMeasurementRow);

    Map<UUID, List<ChartPointDto>> trendByParamId = fetchTrends(rows);

    List<MeasurementResponseDto> data =
        rows.stream()
            .map(row ->
                new MeasurementResponseDto(
                    row.sensorParameterId(),
                    row.dasKey(),
                    row.experimentName(),
                    row.experimentAbbreviation(),
                    row.sensorName(),
                    row.sensorParameterName(),
                    row.newestMeasurement(),
                    row.measureValue(),
                    row.unit().name(),
                    row.sensorType(),
                    new CoordinatesDto(row.x(), row.y(), row.z()),
                    row.alarmLimitFrom() == null
                        ? null
                        : new AlarmLimitsDto(row.alarmLimitFrom(), row.alarmLimitTo()),
                    row.notificationActive(),
                    row.timeout(),
                    row.rangeLimitFrom() == null
                        ? null
                        : new RangeLimitsDto(row.rangeLimitFrom(), row.rangeLimitTo()),
                    row.active(),
                    row.comment(),
                    trendByParamId.getOrDefault(row.sensorParameterId(), List.of()),
                    row.measurementStatus(),
                    // TODO: read from the latest reading once the pipeline stores this status in
                    // sensor_reading (sensor range)
                    null,
                    row.timedOut()))
            .toList();

    boolean needsReadings =
        request.filterModel() != null
            && (request.filterModel().containsKey("measureValue")
                || request.filterModel().containsKey("newestMeasurement")
                // dasKey resolves against latest_readings too (see
                // LatestReadingProjections.DAS_KEY)
                || request.filterModel().containsKey("dasKey"));

    int totalCount =
        dsl.fetchCount(
            dsl.select(SENSORS.ID)
                .from(needsReadings ? JOINED_FROM : BASE_TABLE)
                .where(criteria.condition()));

    return new PagedResult<>(data, totalCount);
  }

  // A per-row correlated "trend" subquery would re-run this range scan once per page row. Since
  // trend is display-only - it never participates in sort/filter/pagination, unlike
  // latest_readings above - it is split out into a single batched range scan for exactly this
  // page's parameter ids instead.
  private Map<UUID, List<ChartPointDto>> fetchTrends(List<MeasurementRow> rows) {
    if (rows.isEmpty()) {
      return Map.of();
    }

    List<UUID> parameterIds = rows.stream().map(MeasurementRow::sensorParameterId).toList();
    // from a bucket boundary, so the first bucket is averaged over all of its readings too
    OffsetDateTime trendFrom =
        bucketFloor(OffsetDateTime.now(clock).minus(TREND_RANGE), TREND_BUCKET);
    Field<OffsetDateTime> bucketStart = bucketStart(TREND_BUCKET);

    return dsl.select(SENSOR_READING.SENSOR_PARAMETER_ID, bucketStart, averageNormValue())
        // readings only through the parameter, even for the ids of a page that was just read
        // (see "Sensor readings: read access" in db/schema/V1__baseline.sql)
        .from(SENSOR_PARAMETER)
        .join(SENSOR_READING)
        .on(SENSOR_READING.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
        .where(SENSOR_PARAMETER.ID.in(parameterIds))
        .and(SENSOR_PARAMETER.DELETED_AT.isNull())
        .and(SENSOR_READING.TIMESTAMP.ge(trendFrom))
        .groupBy(SENSOR_READING.SENSOR_PARAMETER_ID, bucketStart)
        .orderBy(bucketStart.asc())
        .fetchGroups(
            SENSOR_READING.SENSOR_PARAMETER_ID, r -> new ChartPointDto(r.value2(), r.value3()));
  }

  // Mirrors MeasurementResponseDto minus "trend", which is fetched and merged separately by
  // fetchTrends() (see findPaged above).
  private record MeasurementRow(
      UUID sensorParameterId,
      String dasKey,
      String experimentName,
      String experimentAbbreviation,
      String sensorName,
      String sensorParameterName,
      OffsetDateTime newestMeasurement,
      Double measureValue,
      MeasurementStatus measurementStatus,
      Unit unit,
      String sensorType,
      Double x,
      Double y,
      Double z,
      Double alarmLimitFrom,
      Double alarmLimitTo,
      Boolean notificationActive,
      Integer timeout,
      Double rangeLimitFrom,
      Double rangeLimitTo,
      Boolean timedOut,
      Boolean active,
      String comment) {}

  private static MeasurementRow toMeasurementRow(Record r) {
    return new MeasurementRow(
        r.get(SENSOR_PARAMETER.ID),
        r.get(DAS_KEY),
        r.get(EXPERIMENTS.NAME),
        r.get(EXPERIMENTS.ABBREVIATION),
        r.get(SENSORS.NAME),
        r.get(SENSOR_PARAMETER.NAME),
        r.get(LATEST_READINGS.field(SENSOR_READING.TIMESTAMP)),
        r.get(LATEST_READINGS.field(SENSOR_READING.NORM_VALUE)),
        r.get(LATEST_READINGS.field(SENSOR_READING.STATUS)),
        r.get(SENSOR_PARAMETER.UNIT),
        r.get(SENSOR_TYPES.NAME),
        r.get(SENSORS.X),
        r.get(SENSORS.Y),
        r.get(SENSORS.Z),
        r.get(SENSOR_PARAMETER.LOWER_ALARM_LIMIT),
        r.get(SENSOR_PARAMETER.UPPER_ALARM_LIMIT),
        r.get(SENSOR_PARAMETER.NOTIFICATION_ACTIVE),
        r.get(SENSOR_PARAMETER.TIMEOUT),
        r.get(SENSOR_PARAMETER.LOWER_RANGE_LIMIT),
        r.get(SENSOR_PARAMETER.UPPER_RANGE_LIMIT),
        r.get(TIMED_OUT),
        r.get(SENSORS.ACTIVE),
        r.get(SENSORS.COMMENT));
  }
}
