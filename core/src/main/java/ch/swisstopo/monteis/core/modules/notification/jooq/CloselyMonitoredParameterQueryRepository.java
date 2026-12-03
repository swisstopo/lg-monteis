package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.EXPERIMENTS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured.SENSOR_READING_SECURED;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.DAS_KEY;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.LATEST_READINGS;
import static org.jooq.Records.mapping;
import static org.jooq.impl.DSL.trueCondition;

import ch.swisstopo.monteis.core.modules.notification.query.CloselyMonitoredParameterQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.CloselyMonitoredParameterResponseDto;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class CloselyMonitoredParameterQueryRepository implements CloselyMonitoredParameterQuery {

  private final DSLContext dsl;

  public CloselyMonitoredParameterQueryRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  @Override
  public List<CloselyMonitoredParameterResponseDto> findCloselyMonitoredParameters() {
    return dsl.select(
            SENSOR_PARAMETER.ID,
            SENSORS.NAME,
            SENSOR_PARAMETER.NAME,
            DAS_KEY,
            LATEST_READINGS.field(SENSOR_READING_SECURED.TIMESTAMP),
            SENSORS.ACTIVE,
            SENSOR_PARAMETER.ACTIVE,
            EXPERIMENTS.NAME)
        .from(SENSOR_PARAMETER)
        .join(SENSORS)
        .on(SENSOR_PARAMETER.SENSOR_ID.eq(SENSORS.ID))
        .leftJoin(EXPERIMENTS)
        .on(SENSORS.MAIN_EXPERIMENT.eq(EXPERIMENTS.ID))
        .leftJoin(LATEST_READINGS)
        .on(trueCondition())
        .where(SENSOR_PARAMETER.CLOSELY_MONITORED.isTrue())
        .orderBy(SENSORS.NAME.asc(), SENSOR_PARAMETER.NAME.asc())
        .fetch(mapping(CloselyMonitoredParameterResponseDto::new));
  }
}
