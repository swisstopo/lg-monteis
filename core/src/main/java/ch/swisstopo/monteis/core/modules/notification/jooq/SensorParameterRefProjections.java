package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSORS;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.modules.measurement.jooq.LatestReadingProjections.DAS_KEY_VALUE;
import static org.jooq.impl.DSL.row;

import ch.swisstopo.monteis.core.modules.notification.web.dto.outbound.SensorParameterRefDto;
import org.jooq.SelectField;

final class SensorParameterRefProjections {

  // DAS_KEY_VALUE reads LATEST_READINGS: the query has to join it
  static final SelectField<SensorParameterRefDto> SENSOR_PARAMETER_REF =
      row(
              SENSOR_PARAMETER.ID,
              SENSORS.NAME,
              SENSOR_PARAMETER.NAME,
              DAS_KEY_VALUE,
              SENSORS.ACTIVE,
              SENSOR_PARAMETER.ACTIVE)
          .mapping(SensorParameterRefDto::new);

  private SensorParameterRefProjections() {}
}
