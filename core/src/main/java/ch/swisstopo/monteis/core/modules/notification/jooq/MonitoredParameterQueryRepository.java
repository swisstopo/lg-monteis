package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.EXPERIMENTS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.EXPERIMENT_SENSOR;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured.SENSOR_READING_SECURED;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.DAS_KEY_VALUE;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.LATEST_READINGS;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.trueCondition;

import ch.swisstopo.monteis.contracts.MeasurementStatus;
import ch.swisstopo.monteis.core.modules.notification.query.MonitoredParameterQuery;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.MonitoredParameterResponseDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.MonitoredParameterResponseDto.LatestReadingDto;
import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.MonitoredParameterResponseDto.MonitoredParameterRefDto;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.MainExperimentRefDto;
import java.util.List;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.SelectField;
import org.jooq.Table;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class MonitoredParameterQueryRepository implements MonitoredParameterQuery {

  private static final SelectField<MonitoredParameterResponseDto> MONITORED_PARAMETER =
      row(
              SENSORS.ID,
              SENSORS.NAME,
              SENSORS.ACTIVE,
              row(EXPERIMENTS.ID, EXPERIMENTS.NAME)
                  // left join => all null row, mapped to no ref instead of an empty one
                  .mapping((id, name) -> id == null ? null : new MainExperimentRefDto(id, name)),
              DAS_KEY_VALUE,
              row(
                      SENSOR_PARAMETER.ID,
                      SENSOR_PARAMETER.NAME,
                      SENSOR_PARAMETER.ACTIVE,
                      SENSOR_PARAMETER.UNIT.convertFrom(unit -> Unit.valueOf(unit.name())))
                  .mapping(MonitoredParameterRefDto::new),
              row(
                      LATEST_READINGS.field(SENSOR_READING_SECURED.TIMESTAMP),
                      LATEST_READINGS.field(SENSOR_READING_SECURED.NORM_VALUE),
                      LATEST_READINGS
                          .field(SENSOR_READING_SECURED.STATUS)
                          .convertFrom(MeasurementStatus::fromDbValue))
                  // left join => all null row, mapped to no reading instead of an empty one
                  .mapping((timestamp, value, status) ->
                      timestamp == null ? null : new LatestReadingDto(timestamp, value, status)))
          .mapping(MonitoredParameterResponseDto::new);

  private final DSLContext dsl;

  public MonitoredParameterQueryRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  @Override
  public List<MonitoredParameterResponseDto> findNotifyingParametersOf(UUID experimentId) {
    return find(
        monitoredParameters()
            .join(EXPERIMENT_SENSOR)
            .on(EXPERIMENT_SENSOR.SENSOR_ID.eq(SENSORS.ID)),
        EXPERIMENT_SENSOR
            .EXPERIMENT_ID
            .eq(experimentId)
            .and(SENSOR_PARAMETER.NOTIFICATION_ACTIVE.isTrue()));
  }

  @Override
  public List<MonitoredParameterResponseDto> findCloselyMonitoredParameters() {
    return find(monitoredParameters(), SENSOR_PARAMETER.CLOSELY_MONITORED.isTrue());
  }

  private List<MonitoredParameterResponseDto> find(Table<?> from, Condition condition) {
    return dsl.select(MONITORED_PARAMETER)
        .from(from)
        .where(condition)
        .orderBy(SENSORS.NAME.asc(), SENSOR_PARAMETER.NAME.asc())
        .fetch(Record1::value1);
  }

  private static Table<Record> monitoredParameters() {
    return SENSOR_PARAMETER
        .join(SENSORS)
        .on(SENSOR_PARAMETER.SENSOR_ID.eq(SENSORS.ID))
        .leftJoin(EXPERIMENTS)
        .on(SENSORS.MAIN_EXPERIMENT.eq(EXPERIMENTS.ID))
        .leftJoin(LATEST_READINGS)
        .on(trueCondition());
  }
}
