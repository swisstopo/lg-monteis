package ch.swisstopo.monteis.core.modules.measurement.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReading.SENSOR_READING;
import static org.junit.jupiter.api.Assertions.*;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequest;
import ch.swisstopo.monteis.core.infrastructure.query.PagedResult;
import ch.swisstopo.monteis.core.infrastructure.query.SortDirection;
import ch.swisstopo.monteis.core.infrastructure.query.SortModelItem;
import ch.swisstopo.monteis.core.infrastructure.query.TextFilterModel;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport;
import ch.swisstopo.monteis.core.modules.experiment.domain.Status;
import ch.swisstopo.monteis.core.modules.experiment.web.dto.nested.PeriodDto;
import ch.swisstopo.monteis.core.modules.experiment.web.dto.outbound.ExperimentResponseDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.nested.ChartPointDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.ChartDataResponseDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.MeasurementResponseDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.SensorDetailParameterResponseDto;
import ch.swisstopo.monteis.core.modules.measurement.web.dto.outbound.SensorDetailResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.domain.AlarmLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.Formula;
import ch.swisstopo.monteis.core.modules.sensor.domain.RangeLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorParameter;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorType;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.jooq.JooqSensorRepository;
import java.time.Duration;
import java.time.LocalDate;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record3;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/**
 * Exercises {@link MeasurementQueryRepository} against the seeded dev dataset (see {@code
 * db/seed}). {@code findMeasurements} takes a {@code
 * sensor_parameter.id}, not a sensor id - each sensor below is seeded with exactly one parameter:
 *
 * <ul>
 *   <li>TEMP-1's parameter (alias temperature) — experiment "Mont Terri Alpha"
 *   <li>PRESS-1&amp;2's parameter (alias pressure) — experiments "Mont Terri Alpha"
 *       &amp; "Mont Terri Beta"
 *   <li>DISP-2's parameter (alias displacement) — experiment "Mont Terri Beta"
 *   <li>FLOW-2's parameter (alias flow) — experiment "Mont Terri Beta"
 *   <li>FLOW-Admin's parameter (alias flow) — no experiment, admin-only
 * </ul>
 *
 * <p>Each of these sensors has readings spaced 5 minutes apart, spanning the 365 days before the
 * seed migration ran, so a sufficiently wide {@code [from, to]} window reliably covers all of them
 * regardless of when in the test run this class executes. Tests run as admin unless the
 * row-level-security behavior itself is under test.
 *
 * <p>Access is still governed at the sensor level: {@code sensor_parameter} carries the same
 * row-level security as {@code sensors} (filtered via {@code can_access_sensor(sensor_id)}), so a
 * parameter is visible exactly when its parent sensor is. The repository reads one parameter per
 * call and returns an empty {@link Optional} both when the parameter does not exist and when
 * row-level security hides it, so that the API cannot be used to probe for the existence of
 * sensors the caller may not see.
 */
@IT
class MeasurementQueryRepositoryIT {

  // uuids match the seeding script
  private static final UUID TEMP_1_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000401");
  private static final UUID DISP_2_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000403");
  private static final UUID FLOW_ADMIN_PARAM =
      UUID.fromString("00000000-0000-7000-8000-000000000405");
  private static final UUID TEMP_1_SENSOR = UUID.fromString("00000000-0000-7000-8000-000000000201");
  // TEMP-1 belongs to experiment Alpha (...301) only
  private static final UUID EXPERIMENT_ALPHA =
      UUID.fromString("00000000-0000-7000-8000-000000000301");
  private static final UUID EXPERIMENT_BETA =
      UUID.fromString("00000000-0000-7000-8000-000000000302");
  private static final LocalDate DETAIL_TODAY = LocalDate.of(2024, Month.JANUARY, 1);
  private static final UUID NON_EXISTENT_ID = UUID.randomUUID();
  private static final List<UUID> EXPERIMENT_1_ONLY =
      List.of(UUID.fromString("00000000-0000-7000-8000-000000000301"));

  @Autowired private MeasurementQueryRepository repository;

  @Autowired private DSLContext dsl;

  @Autowired private JooqSensorRepository sensorRepository;

  private final OffsetDateTime wideFrom = OffsetDateTime.now().minusDays(1);
  private final OffsetDateTime wideTo = OffsetDateTime.now().plusMinutes(5);

  @Test
  @Transactional
  void should_fetch_measurements_for_single_sensor_within_wide_range() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Act
      Optional<ChartDataResponseDto> result =
          repository.findChartData(TEMP_1_PARAM, wideFrom, wideTo);

      // Assert
      assertTrue(result.isPresent());
      ChartDataResponseDto dto = result.get();
      assertEquals(TEMP_1_PARAM, dto.id());
      assertEquals("SOL_EXPERTS__TEMP-1__temperature", dto.dasKey());
      assertEquals("monteis-001 - Temperature Param", dto.name());
      assertFalse(dto.points().isEmpty(), "Seed script generates readings for TEMP-1");
    });
  }

  @Test
  @Transactional
  void should_return_points_ordered_ascending_by_timestamp() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Act
      List<ChartPointDto> points = dataOf(TEMP_1_PARAM, wideFrom, wideTo);

      // Assert
      for (int i = 0; i < points.size() - 1; i++) {
        OffsetDateTime current = points.get(i).timestamp();
        OffsetDateTime next = points.get(i + 1).timestamp();
        assertTrue(
            current.isBefore(next) || current.isEqual(next),
            "Point at index " + i + " must not be after the following point");
      }
    });
  }

  @Test
  @Transactional
  void should_return_norm_value_not_raw_value_as_chart_point_value() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange: read the earliest raw reading directly, bypassing the mapping under test
      Record3<OffsetDateTime, Double, Double> earliestReading =
          dsl.select(SENSOR_READING.TIMESTAMP, SENSOR_READING.RAW_VALUE, SENSOR_READING.NORM_VALUE)
              .from(SENSOR_READING)
              .where(SENSOR_READING.DAS_KEY.eq("SOL_EXPERTS__TEMP-1__temperature"))
              .orderBy(SENSOR_READING.TIMESTAMP.asc())
              .limit(1)
              .fetchOne();
      OffsetDateTime timestamp = earliestReading.value1();
      Double rawValue = earliestReading.value2();
      Double normValue = earliestReading.value3();
      // Seed formula is raw * 0.98 with raw in [20, 80], so they can never coincide
      assertNotEquals(rawValue, normValue, "Fixture assumption: raw and norm values differ");

      // Act: fetch exactly that one reading through the repository
      ChartPointDto point = dataOf(TEMP_1_PARAM, timestamp, timestamp).getFirst();

      // Assert
      assertEquals(normValue, point.value());
    });
  }

  @Test
  @Transactional
  void should_resolve_each_sensor_independently() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Act: the endpoint serves one sensor per call, so each id resolves on its own
      Optional<ChartDataResponseDto> temp =
          repository.findChartData(TEMP_1_PARAM, wideFrom, wideTo);
      Optional<ChartDataResponseDto> disp =
          repository.findChartData(DISP_2_PARAM, wideFrom, wideTo);

      // Assert
      assertEquals("SOL_EXPERTS__TEMP-1__temperature", temp.orElseThrow().dasKey());
      assertEquals("SOL_EXPERTS__DISP-2__displacement", disp.orElseThrow().dasKey());
    });
  }

  @Test
  @Transactional
  void should_return_sensor_with_empty_data_when_no_readings_in_range() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange: a window far in the future, after every seeded reading
      OffsetDateTime futureFrom = OffsetDateTime.now().plusDays(10);
      OffsetDateTime futureTo = futureFrom.plusHours(1);

      // Act
      Optional<ChartDataResponseDto> result =
          repository.findChartData(TEMP_1_PARAM, futureFrom, futureTo);

      // Assert: the sensor itself is still returned, just with no data points
      assertTrue(result.isPresent());
      assertTrue(result.get().points().isEmpty());
    });
  }

  @Test
  @Transactional
  void should_return_empty_when_id_does_not_exist() {
    SecurityContextTestSupport.runAsAdmin(
        () -> assertTrue(repository.findChartData(NON_EXISTENT_ID, wideFrom, wideTo).isEmpty()));
  }

  @Test
  @Transactional
  void should_exclude_admin_only_sensor_for_regular_user_without_access() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        // FLOW-Admin belongs to no experiment, explicitly requesting its id must not help
        () -> assertTrue(repository.findChartData(FLOW_ADMIN_PARAM, wideFrom, wideTo).isEmpty()));
  }

  @Test
  @Transactional
  void should_include_sensor_for_regular_user_with_matching_experiment() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        () -> {
          // Act: TEMP-1 belongs to experiment 1
          Optional<ChartDataResponseDto> result =
              repository.findChartData(TEMP_1_PARAM, wideFrom, wideTo);

          // Assert
          assertTrue(result.isPresent());
          assertEquals("SOL_EXPERTS__TEMP-1__temperature", result.get().dasKey());
          assertFalse(result.get().points().isEmpty());
        });
  }

  @Test
  @Transactional
  void should_include_admin_only_sensor_for_admin() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Act
      Optional<ChartDataResponseDto> result =
          repository.findChartData(FLOW_ADMIN_PARAM, wideFrom, wideTo);

      // Assert
      assertTrue(result.isPresent());
      assertEquals("SOL_EXPERTS__FLOW-Admin__flow", result.get().dasKey());
      assertFalse(result.get().points().isEmpty());
    });
  }

  @Test
  @Transactional
  void should_exclude_sensor_from_other_experiment_for_regular_user() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        // DISP-2 belongs only to experiment 2
        () -> assertTrue(repository.findChartData(DISP_2_PARAM, wideFrom, wideTo).isEmpty()));
  }

  /**
   * Guards the row-level-security boundary at the reading level rather than the sensor level: a
   * caller who cannot see DISP-2 must also not see any of its readings leak into the measurement
   * table, which reads the readings directly from sensor_reading, only through the parameters the
   * caller can see.
   */
  @Test
  @Transactional
  void should_not_leak_readings_of_invisible_sensors_into_the_measurement_table() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        () -> {
          List<String> dasKeysOfShownReadings =
              repository.findPaged(new PagedRequest(0, 100, List.of(), Map.of())).rows().stream()
                  .filter(row -> row.newestMeasurement() != null)
                  .map(MeasurementResponseDto::dasKey)
                  .distinct()
                  .sorted()
                  .toList();

          assertEquals(
              List.of("SOL_EXPERTS__PRESS-1&2__pressure", "SOL_EXPERTS__TEMP-1__temperature"),
              dasKeysOfShownReadings);
        });
  }

  @Test
  @Transactional
  void should_include_reading_exactly_at_from_and_to_boundary() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      ChartPointDto earliestPoint = dataOf(TEMP_1_PARAM, wideFrom, wideTo).getFirst();
      OffsetDateTime boundary = earliestPoint.timestamp();

      // Act: from == to == the reading's exact timestamp
      List<ChartPointDto> points = dataOf(TEMP_1_PARAM, boundary, boundary);

      // Assert
      assertEquals(1, points.size());
      assertEquals(earliestPoint, points.getFirst());
    });
  }

  @Test
  @Transactional
  void should_exclude_reading_when_to_is_one_microsecond_before_earliest_reading() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      OffsetDateTime earliestTimestamp =
          dataOf(TEMP_1_PARAM, wideFrom, wideTo).getFirst().timestamp();

      // Act: `to` lands one microsecond (the column's precision) before the earliest reading
      List<ChartPointDto> points =
          dataOf(TEMP_1_PARAM, wideFrom, earliestTimestamp.minusNanos(1_000));

      // Assert
      assertTrue(points.isEmpty());
    });
  }

  @Test
  @Transactional
  void should_exclude_reading_when_from_is_one_microsecond_after_latest_reading() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      OffsetDateTime latestTimestamp = dataOf(TEMP_1_PARAM, wideFrom, wideTo).getLast().timestamp();

      // Act: `from` lands one microsecond (the column's precision) after the latest reading
      List<ChartPointDto> points = dataOf(TEMP_1_PARAM, latestTimestamp.plusNanos(1_000), wideTo);

      // Assert
      assertTrue(points.isEmpty());
    });
  }

  private List<ChartPointDto> dataOf(UUID id, OffsetDateTime from, OffsetDateTime to) {
    return repository.findChartData(id, from, to).orElseThrow().points();
  }

  @Test
  @Transactional
  void should_return_one_point_per_bucket_aligned_to_bucket_boundaries_in_ascending_order() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Act
      ChartDataResponseDto dto =
          repository
              .findBucketedChartData(TEMP_1_PARAM, wideFrom, wideTo, Duration.ofMinutes(30))
              .orElseThrow();

      // Assert: ~1 day of 5-minute readings collapses into at most 49 half-hour buckets
      assertEquals("SOL_EXPERTS__TEMP-1__temperature", dto.dasKey());
      List<ChartPointDto> points = dto.points();
      assertFalse(points.isEmpty());
      assertTrue(points.size() <= 49, "got " + points.size() + " points");
      for (int i = 0; i < points.size(); i++) {
        OffsetDateTime ts = points.get(i).timestamp().withOffsetSameInstant(ZoneOffset.UTC);
        assertEquals(0, ts.getMinute() % 30, "bucket start " + ts + " not on a 30-min mark");
        assertEquals(0, ts.getSecond());
        assertEquals(0, ts.getNano());
        if (i > 0) {
          assertTrue(points.get(i - 1).timestamp().isBefore(points.get(i).timestamp()));
        }
      }
    });
  }

  @Test
  @Transactional
  void should_average_the_norm_values_of_all_readings_within_a_bucket() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange: pick a full bucket from the middle of the window and average it independently
      ChartPointDto bucket =
          repository
              .findBucketedChartData(TEMP_1_PARAM, wideFrom, wideTo, Duration.ofHours(1))
              .orElseThrow()
              .points()
              .get(5);
      OffsetDateTime bucketStart = bucket.timestamp();
      List<ChartPointDto> rawInBucket =
          dataOf(TEMP_1_PARAM, bucketStart, bucketStart.plusHours(1).minusNanos(1_000));
      double expectedAverage =
          rawInBucket.stream().mapToDouble(ChartPointDto::value).average().orElseThrow();

      // Assert
      assertFalse(rawInBucket.isEmpty());
      assertEquals(expectedAverage, bucket.value(), 1e-9);
    });
  }

  @Test
  @Transactional
  void should_keep_bucket_values_stable_regardless_of_requested_range_start() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Act: same window, start shifted by 37 minutes - no bucket may move, not even the first
      // one, which the shifted range starts in the middle of
      OffsetDateTime shiftedFrom = wideFrom.plusMinutes(37);
      List<ChartPointDto> original =
          repository
              .findBucketedChartData(TEMP_1_PARAM, wideFrom, wideTo, Duration.ofMinutes(30))
              .orElseThrow()
              .points();
      List<ChartPointDto> shifted =
          repository
              .findBucketedChartData(TEMP_1_PARAM, shiftedFrom, wideTo, Duration.ofMinutes(30))
              .orElseThrow()
              .points();

      // Assert: the shifted series is the tail of the original one, bucket for bucket
      assertFalse(shifted.isEmpty());
      assertTrue(shifted.size() < original.size());
      assertTrue(shifted.getFirst().timestamp().isBefore(shiftedFrom), "starts mid-bucket");
      List<ChartPointDto> originalTail =
          original.subList(original.size() - shifted.size(), original.size());
      for (int i = 0; i < shifted.size(); i++) {
        assertEquals(originalTail.get(i).timestamp(), shifted.get(i).timestamp());
        // avg over doubles depends on the row order in the last digits
        assertEquals(originalTail.get(i).value(), shifted.get(i).value(), 1e-9);
      }
    });
  }

  @Test
  @Transactional
  void should_average_the_edge_buckets_over_all_their_readings_when_range_cuts_them() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange: a range that starts and ends in the middle of an hour
      Duration bucket = Duration.ofHours(1);
      OffsetDateTime from =
          MeasurementQueryRepository.bucketFloor(wideFrom, bucket).plusMinutes(40);
      OffsetDateTime to = from.plusHours(5).minusMinutes(20);

      // Act
      List<ChartPointDto> points =
          repository.findBucketedChartData(TEMP_1_PARAM, from, to, bucket).orElseThrow().points();

      // Assert: first and last bucket hold the average of their whole hour
      assertEquals(from.minusMinutes(40).toInstant(), points.getFirst().timestamp().toInstant());
      assertEquals(to.minusMinutes(20).toInstant(), points.getLast().timestamp().toInstant());
      for (ChartPointDto edge : List.of(points.getFirst(), points.getLast())) {
        double expectedAverage =
            dataOf(TEMP_1_PARAM, edge.timestamp(), edge.timestamp().plus(bucket).minusNanos(1_000))
                .stream()
                .mapToDouble(ChartPointDto::value)
                .average()
                .orElseThrow();
        assertEquals(expectedAverage, edge.value(), 1e-9);
      }
    });
  }

  @Test
  void should_snap_instants_to_the_bucket_grid() {
    Duration bucket = Duration.ofMinutes(30);
    OffsetDateTime boundary = OffsetDateTime.parse("2024-03-05T10:30:00Z");
    OffsetDateTime inside = boundary.plusMinutes(7).plusNanos(1);

    assertEquals(boundary, MeasurementQueryRepository.bucketFloor(boundary, bucket));
    assertEquals(boundary, MeasurementQueryRepository.bucketFloor(inside, bucket));
    assertEquals(boundary, MeasurementQueryRepository.bucketCeil(boundary, bucket));
    assertEquals(boundary.plus(bucket), MeasurementQueryRepository.bucketCeil(inside, bucket));
    // before the origin (2000-01-03) too
    OffsetDateTime early = OffsetDateTime.parse("2000-01-02T23:50:00Z");
    assertEquals(
        OffsetDateTime.parse("2000-01-02T23:30:00Z"),
        MeasurementQueryRepository.bucketFloor(early, bucket));
    // multi-day buckets start where TimescaleDB's time_bucket starts them (default origin)
    assertEquals(
        OffsetDateTime.parse("2026-12-21T00:00:00Z"),
        MeasurementQueryRepository.bucketFloor(
            OffsetDateTime.parse("2026-12-22T12:00:00Z"), Duration.ofDays(3)));
  }

  @Test
  @Transactional
  void should_return_empty_bucketed_series_when_id_does_not_exist() {
    SecurityContextTestSupport.runAsAdmin(() ->
        assertTrue(
            repository
                .findBucketedChartData(NON_EXISTENT_ID, wideFrom, wideTo, Duration.ofMinutes(30))
                .isEmpty()));
  }

  @Test
  @Transactional
  void should_exclude_sensor_from_bucketed_series_for_regular_user_without_access() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        () ->
            assertTrue(
                repository
                    .findBucketedChartData(DISP_2_PARAM, wideFrom, wideTo, Duration.ofMinutes(30))
                    .isEmpty()));
  }

  @Test
  @Transactional
  void should_map_all_fields_of_a_measurement_row() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of(
                  "dasKey",
                  new TextFilterModel("equals", "SOL_EXPERTS__TEMP-1__temperature", null)));

      // when
      PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

      // then
      assertEquals(1, result.totalCount());
      MeasurementResponseDto row = result.rows().getFirst();
      assertEquals(TEMP_1_PARAM, row.sensorParameterId());
      assertEquals("SOL_EXPERTS__TEMP-1__temperature", row.dasKey());
      assertEquals("Mont Terri Alpha", row.experimentName());
      assertEquals("monteis-001", row.sensorName());
      assertEquals("Temperature Param", row.sensorParameterName());
      assertNotNull(row.newestMeasurement());
      assertNotNull(row.measureValue());
      assertEquals("KELVIN", row.unit());
      assertEquals("Temperature", row.sensorType());
      assertEquals(100.0, row.coordinates().x());
      assertEquals(200.0, row.coordinates().y());
      assertEquals(300.0, row.coordinates().z());
      assertEquals(-50.0, row.alarmLimits().lower());
      assertEquals(100.0, row.alarmLimits().upper());
      assertEquals(true, row.active());
      assertEquals("Air temperature sensor near ventilation intake", row.comment());
      assertFalse(row.trend().isEmpty());
    });
  }

  @Test
  @Transactional
  void should_include_trend_points_from_the_last_four_days_ordered_ascending() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of(
                  "dasKey",
                  new TextFilterModel("equals", "SOL_EXPERTS__TEMP-1__temperature", null)));

      // when
      List<ChartPointDto> trend = repository.findPaged(request).rows().getFirst().trend();

      // then: seed data has readings every 5 minutes for the past year, so the trend window
      // (now - 4 days) is never empty; it is averaged per hour, so at most one point per hour
      assertFalse(trend.isEmpty());
      long maxBuckets =
          MeasurementQueryRepository.TREND_RANGE.dividedBy(MeasurementQueryRepository.TREND_BUCKET)
              + 1;
      assertTrue(trend.size() <= maxBuckets, "got " + trend.size() + " points");
      // the first bucket may start up to one bucket before the window start
      OffsetDateTime earliest =
          OffsetDateTime.now()
              .minus(MeasurementQueryRepository.TREND_RANGE)
              .minus(MeasurementQueryRepository.TREND_BUCKET);
      for (int i = 0; i < trend.size(); i++) {
        assertTrue(trend.get(i).timestamp().isAfter(earliest));
        if (i > 0) {
          assertTrue(trend.get(i - 1).timestamp().isBefore(trend.get(i).timestamp()));
        }
      }
    });
  }

  /**
   * Trend is fetched via a separate batched query keyed by {@code sensor_parameter_id} and merged
   * back onto each row in Java (see {@code MeasurementQueryRepository.fetchTrends}) - this guards
   * against a grouping/zip bug that could silently swap or duplicate trend lists across rows of a
   * multi-row page.
   */
  @Test
  @Transactional
  void should_not_mix_up_trend_points_across_rows_of_a_multi_row_page() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given: the 4 fixed "monteis-*" sensors, each with its own parameter and readings
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of("sensorName", new TextFilterModel("contains", "monteis", null)));

      // when
      List<MeasurementResponseDto> rows = repository.findPaged(request).rows();

      // then: each row's trend matches what the single-parameter bucketed query returns for its
      // own sensor_parameter_id
      assertEquals(4, rows.size());
      for (MeasurementResponseDto row : rows) {
        // from the trend's own first bucket: the window start depends on each query's "now"
        List<ChartPointDto> actual = row.trend();
        List<ChartPointDto> expected =
            repository
                .findBucketedChartData(
                    row.sensorParameterId(),
                    actual.getFirst().timestamp(),
                    OffsetDateTime.now(),
                    MeasurementQueryRepository.TREND_BUCKET)
                .orElseThrow()
                .points();

        String message =
            "trend for " + row.sensorName() + " must match its own sensor_parameter_id";
        assertEquals(expected.size(), actual.size(), message);
        for (int i = 0; i < expected.size(); i++) {
          assertEquals(expected.get(i).timestamp(), actual.get(i).timestamp(), message);
          // avg over doubles depends on the row order in the last digits
          assertEquals(expected.get(i).value(), actual.get(i).value(), 1e-9, message);
        }
      }

      // and: sanity-check the rows don't all coincidentally share one identical trend list,
      // which would mask a bug that always grouped everything under a single key
      long distinctTrends = rows.stream().map(MeasurementResponseDto::trend).distinct().count();
      assertTrue(distinctTrends > 1, "fixture sanity check: sensors have distinct trends");
    });
  }

  @Test
  @Transactional
  void should_fall_back_to_composed_das_key_when_parameter_has_no_readings_yet() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given: a freshly created sensor/parameter has no matching row in TimescaleDB, so
      // DAS_KEY must fall back to composing it from current metadata
      Formula formula = new Formula();
      formula.setExpression("x");
      SensorParameter parameter =
          new SensorParameter(
              "NoReadingFallbackParam",
              "voltage",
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
              true);
      Sensor sensor =
          new Sensor(
              "No Reading Sensor",
              "NOREAD-1",
              Das.SOL_EXPERTS,
              null,
              null,
              new Coordinates(0d, 0d, 0d),
              true,
              null);
      sensor.setParameters(new ArrayList<>(List.of(parameter)));
      sensorRepository.create(sensor);

      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of(
                  "sensorParameterName",
                  new TextFilterModel("contains", "noreadingfallback", null)));

      // when
      PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

      // then
      assertEquals(1, result.totalCount());
      MeasurementResponseDto row = result.rows().getFirst();
      assertEquals("SOL_EXPERTS__NOREAD-1__voltage", row.dasKey());
      assertNull(row.newestMeasurement());
      assertTrue(row.trend().isEmpty());
    });
  }

  @Test
  @Transactional
  void should_default_sort_by_sensor_id_ascending_when_no_sort_model_given() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given: narrows the 5 fixed seeded sensors down to the 4 named "monteis-*" (excludes
      // "ADMIN" and any bulk-* load-testing sensors)
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of("sensorName", new TextFilterModel("contains", "monteis", null)));

      // when
      List<MeasurementResponseDto> rows = repository.findPaged(request).rows();

      // then: fixed sensor ids ascend TEMP-1 (...201) < PRESS-1&2 (...202) < DISP-2 (...203)
      // < FLOW-2 (...204)
      assertEquals(
          List.of("monteis-001", "monteis-002", "monteis-003", "monteis-004"),
          rows.stream().map(MeasurementResponseDto::sensorName).toList());
    });
  }

  @Test
  @Transactional
  void should_honor_an_explicit_sort_model_over_the_default() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(new SortModelItem("sensorName", SortDirection.DESC)),
              Map.of("sensorName", new TextFilterModel("contains", "monteis", null)));

      // when
      List<MeasurementResponseDto> rows = repository.findPaged(request).rows();

      // then
      assertEquals(
          List.of("monteis-004", "monteis-003", "monteis-002", "monteis-001"),
          rows.stream().map(MeasurementResponseDto::sensorName).toList());
    });
  }

  @Test
  @Transactional
  void should_cap_rows_at_the_requests_limit_while_total_count_reflects_all_matches() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      PagedRequest request =
          new PagedRequest(
              0,
              2,
              List.of(),
              Map.of("sensorName", new TextFilterModel("contains", "monteis", null)));

      // when
      PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

      // then
      assertEquals(4, result.totalCount(), "totalCount reflects all matching rows");
      assertEquals(2, result.rows().size(), "but only the requested page size is returned");
    });
  }

  @Test
  @Transactional
  void should_exclude_admin_only_sensor_from_paged_results_for_regular_user() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        () -> {
          // given: FLOW-Admin belongs to no experiment, explicitly filtering for it must not help
          PagedRequest request =
              new PagedRequest(
                  0,
                  10,
                  List.of(),
                  Map.of(
                      "dasKey",
                      new TextFilterModel("equals", "SOL_EXPERTS__FLOW-Admin__flow", null)));

          // when
          PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

          // then
          assertEquals(0, result.totalCount());
          assertTrue(result.rows().isEmpty());
        });
  }

  @Test
  @Transactional
  void should_include_admin_only_sensor_in_paged_results_for_admin() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of(
                  "dasKey", new TextFilterModel("equals", "SOL_EXPERTS__FLOW-Admin__flow", null)));

      // when
      PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

      // then
      assertEquals(1, result.totalCount());
      MeasurementResponseDto row = result.rows().getFirst();
      assertEquals("ADMIN", row.sensorName());
      assertNull(row.experimentName());
    });
  }

  @Test
  @Transactional
  void should_include_sensor_in_paged_results_for_regular_user_with_matching_experiment() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        () -> {
          // given: TEMP-1 belongs to experiment 1
          PagedRequest request =
              new PagedRequest(
                  0,
                  10,
                  List.of(),
                  Map.of(
                      "dasKey",
                      new TextFilterModel("equals", "SOL_EXPERTS__TEMP-1__temperature", null)));

          // when
          PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

          // then
          assertEquals(1, result.totalCount());
          assertEquals("Mont Terri Alpha", result.rows().getFirst().experimentName());
        });
  }

  @Test
  @Transactional
  void should_exclude_sensor_from_other_experiment_from_paged_results_for_regular_user() {
    SecurityContextTestSupport.runAsUser(
        EXPERIMENT_1_ONLY,
        () -> {
          // given: DISP-2 belongs only to experiment 2
          PagedRequest request =
              new PagedRequest(
                  0,
                  10,
                  List.of(),
                  Map.of(
                      "dasKey",
                      new TextFilterModel("equals", "SOL_EXPERTS__DISP-2__displacement", null)));

          // when
          PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

          // then
          assertEquals(0, result.totalCount());
          assertTrue(result.rows().isEmpty());
        });
  }

  @Test
  @Transactional
  void should_return_empty_page_when_filter_matches_nothing() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of("sensorName", new TextFilterModel("contains", "no-such-sensor-exists", null)));

      // when
      PagedResult<MeasurementResponseDto> result = repository.findPaged(request);

      // then
      assertEquals(0, result.totalCount());
      assertTrue(result.rows().isEmpty());
    });
  }

  @Test
  @Transactional
  void should_return_sensor_with_parameters_and_their_latest_reading() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // when
      SensorDetailResponseDto detail =
          repository.findSensorDetail(TEMP_1_SENSOR, DETAIL_TODAY).orElseThrow();

      // then
      assertEquals(TEMP_1_SENSOR, detail.id());
      assertNotNull(detail.das());
      ExperimentResponseDto mainExperiment = detail.mainExperiment();
      assertNotNull(mainExperiment);
      assertEquals(EXPERIMENT_ALPHA, mainExperiment.id());
      assertEquals("Mont Terri Alpha", mainExperiment.name());
      assertEquals(
          new PeriodDto(LocalDate.of(2024, Month.JANUARY, 15), LocalDate.of(2024, Month.JUNE, 30)),
          mainExperiment.period());
      assertEquals(Status.UPCOMING, mainExperiment.status());
      assertEquals(1, mainExperiment.version());
      assertEquals(12, mainExperiment.sensorCount());
      assertEquals(1, detail.parameters().size());
      SensorDetailParameterResponseDto temperature = detail.parameters().getFirst();
      assertEquals(TEMP_1_PARAM, temperature.id());
      assertNotNull(temperature.formula());
      assertNotNull(temperature.latestParameterReadingValue());
      assertNotNull(temperature.latestParameterReadingValue().status());
      assertNotNull(temperature.latestParameterReadingValue().timestamp());
    });
  }

  @Test
  @Transactional
  void should_return_sensor_without_parameters() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given
      Sensor sensor = sensorRepository.create(buildDetailSensor("DETAIL-NONE"));

      // when
      SensorDetailResponseDto detail =
          repository.findSensorDetail(sensor.getId(), DETAIL_TODAY).orElseThrow();

      // then
      assertEquals(sensor.getId(), detail.id());
      assertNull(detail.mainExperiment());
      assertTrue(detail.parameters().isEmpty());
    });
  }

  @Test
  @Transactional
  void should_return_parameter_without_readings_with_null_latest_reading() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // given: a freshly created parameter has no readings
      Sensor input = buildDetailSensor("DETAIL-NO-READING");
      input.setParameters(new ArrayList<>(List.of(buildDetailParameter())));
      Sensor sensor = sensorRepository.create(input);

      // when
      SensorDetailResponseDto detail =
          repository.findSensorDetail(sensor.getId(), DETAIL_TODAY).orElseThrow();

      // then
      assertEquals(1, detail.parameters().size());
      assertNull(detail.parameters().getFirst().latestParameterReadingValue());
    });
  }

  @Test
  @Transactional
  void should_return_empty_for_unknown_sensor() {
    SecurityContextTestSupport.runAsAdmin(
        () -> assertTrue(repository.findSensorDetail(UUID.randomUUID(), DETAIL_TODAY).isEmpty()));
  }

  @Test
  @Transactional
  void should_return_empty_for_sensor_hidden_by_row_level_security() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_BETA),
        () -> assertTrue(repository.findSensorDetail(TEMP_1_SENSOR, DETAIL_TODAY).isEmpty()));
  }

  private Sensor buildDetailSensor(String name) {
    Sensor sensor =
        new Sensor(
            name, name, Das.SOL_EXPERTS, null, null, new Coordinates(0d, 0d, 0d), true, null);
    sensor.setParameters(new ArrayList<>());
    return sensor;
  }

  private SensorParameter buildDetailParameter() {
    Formula formula = new Formula();
    formula.setExpression("x");
    return new SensorParameter(
        null,
        "param",
        null,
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
}
