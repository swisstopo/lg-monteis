package ch.swisstopo.monteis.core.modules.overview.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured.SENSOR_READING_SECURED;
import static org.jooq.Records.mapping;
import static org.jooq.impl.DSL.lateral;
import static org.jooq.impl.DSL.select;

import ch.swisstopo.monteis.core.jooq.generated.enums.RangeCategory;
import ch.swisstopo.monteis.core.modules.overview.query.QueryInterface;
import ch.swisstopo.monteis.core.modules.overview.web.dto.ReadSimpleMetricDto;
import java.time.OffsetDateTime;
import java.util.List;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
// readOnly=true: required so RlsConnectionProvider's transaction-scoped RLS GUCs actually
// persist for the query (see JooqConfig), and Postgres rejects any write attempted here as
// defense-in-depth. Class-level on purpose since every method here is query-only today — if
// a write method is ever added to this class, give it its own @Transactional (no readOnly)
// explicitly, or it will silently inherit this and fail at the DB.
@Transactional(readOnly = true)
public class OverviewQueryRepository implements QueryInterface {

  private final DSLContext dsl;

  public OverviewQueryRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  // Bounded form: the newest readings are taken per visible parameter (index
  // sensor_reading_sensor_parameter_time_idx) and merged afterwards. A plain ORDER BY timestamp
  // DESC LIMIT n over all visible readings walks the whole hypertable when the caller sees no or
  // hardly any recent readings.
  @Override
  public List<ReadSimpleMetricDto> fetchRecentMetrics(int limit) {
    Table<?> recent =
        lateral(
                select(
                        SENSOR_READING_SECURED.TIMESTAMP,
                        SENSOR_READING_SECURED.DAS_KEY,
                        SENSOR_READING_SECURED.RAW_VALUE,
                        SENSOR_READING_SECURED.NORM_VALUE,
                        SENSOR_READING_SECURED.VERSION,
                        SENSOR_READING_SECURED.STATUS)
                    .from(SENSOR_READING_SECURED)
                    .where(SENSOR_READING_SECURED.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
                    .orderBy(SENSOR_READING_SECURED.TIMESTAMP.desc())
                    .limit(limit))
            .as("recent_readings");
    Field<OffsetDateTime> timestamp = recent.field(SENSOR_READING_SECURED.TIMESTAMP);
    Field<RangeCategory> status = recent.field(SENSOR_READING_SECURED.STATUS);

    return dsl.select(
            timestamp,
            recent.field(SENSOR_READING_SECURED.DAS_KEY),
            recent.field(SENSOR_READING_SECURED.RAW_VALUE),
            recent.field(SENSOR_READING_SECURED.NORM_VALUE),
            recent.field(SENSOR_READING_SECURED.VERSION),
            status,
            SENSOR_PARAMETER.ID)
        .from(SENSOR_PARAMETER)
        .crossJoin(recent)
        .where(SENSOR_PARAMETER.DELETED_AT.isNull())
        .orderBy(timestamp.desc())
        .limit(limit)
        .fetch(
            mapping((ts, dasKey, rawValue, normValue, version, rangeCategory, parameterId) ->
                new ReadSimpleMetricDto(
                    ts,
                    dasKey,
                    rawValue,
                    normValue,
                    version,
                    rangeCategory == null ? null : rangeCategory.getLiteral(),
                    parameterId)));
  }
}
