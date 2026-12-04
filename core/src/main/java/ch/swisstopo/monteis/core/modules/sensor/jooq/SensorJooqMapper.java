package ch.swisstopo.monteis.core.modules.sensor.jooq;

import ch.swisstopo.monteis.core.jooq.generated.tables.records.FormulasRecord;
import ch.swisstopo.monteis.core.jooq.generated.tables.records.SensorParameterRecord;
import ch.swisstopo.monteis.core.jooq.generated.tables.records.SensorTypesRecord;
import ch.swisstopo.monteis.core.jooq.generated.tables.records.SensorsRecord;
import ch.swisstopo.monteis.core.modules.sensor.domain.AlarmLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Formula;
import ch.swisstopo.monteis.core.modules.sensor.domain.RangeLimits;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorParameter;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorType;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

@Mapper(componentModel = "spring")
public interface SensorJooqMapper {

  // --- Parent Sensor Mappings ---

  @Mapping(target = "id", source = "sensorRecord.id")
  @Mapping(target = "name", source = "sensorRecord.name")
  @Mapping(target = "fulcrumId", source = "sensorRecord.fulcrumId")
  @Mapping(target = "version", source = "sensorRecord.version")
  @Mapping(target = "coordinates.x", source = "sensorRecord.x")
  @Mapping(target = "coordinates.y", source = "sensorRecord.y")
  @Mapping(target = "coordinates.z", source = "sensorRecord.z")
  @Mapping(target = "DAS", source = "sensorRecord.das")
  @Mapping(target = "mainExperiment", ignore = true)
  @Mapping(target = "parameters", ignore = true)
  Sensor toDomain(SensorsRecord sensorRecord);

  @Mapping(target = "x", source = "coordinates.x")
  @Mapping(target = "y", source = "coordinates.y")
  @Mapping(target = "z", source = "coordinates.z")
  @Mapping(target = "das", source = "DAS")
  @Mapping(target = "mainExperiment", ignore = true)
  SensorsRecord toRecord(Sensor domain);

  @Mapping(target = "x", source = "coordinates.x")
  @Mapping(target = "y", source = "coordinates.y")
  @Mapping(target = "z", source = "coordinates.z")
  @Mapping(target = "das", source = "DAS")
  @Mapping(target = "mainExperiment", ignore = true)
  void updateRecordFromDomain(Sensor sensor, @MappingTarget SensorsRecord sensorsRecord);

  @Mapping(target = "id", source = "paramRecord.id")
  @Mapping(target = "name", source = "paramRecord.name")
  @Mapping(target = "unit", source = "paramRecord.unit")
  @Mapping(target = "active", source = "paramRecord.active")
  @Mapping(target = "version", source = "paramRecord.version")
  @Mapping(target = "alarmLimits", source = "paramRecord", qualifiedByName = "alarmLimits")
  @Mapping(target = "rangeLimits", source = "paramRecord", qualifiedByName = "rangeLimits")
  @Mapping(target = "notificationActive", source = "paramRecord.notificationActive")
  @Mapping(target = "timeout", source = "paramRecord.timeout")
  @Mapping(target = "notificationTriggerCount", source = "paramRecord.notificationTriggerCount")
  @Mapping(target = "closelyMonitored", source = "paramRecord.closelyMonitored")
  @Mapping(
      target = "specialAlarmLimits",
      source = "paramRecord",
      qualifiedByName = "specialAlarmLimits")
  @Mapping(target = "formula", source = "formulaRecord")
  @Mapping(target = "type", source = "typeRecord")
  SensorParameter toParameterDomain(
      SensorParameterRecord paramRecord,
      FormulasRecord formulaRecord,
      SensorTypesRecord typeRecord);

  @Named("alarmLimits")
  default AlarmLimits toAlarmLimits(SensorParameterRecord r) {
    return r.getLowerAlarmLimit() == null
        ? null
        : new AlarmLimits(r.getLowerAlarmLimit(), r.getUpperAlarmLimit());
  }

  @Named("rangeLimits")
  default RangeLimits toRangeLimits(SensorParameterRecord r) {
    return r.getLowerRangeLimit() == null
        ? null
        : new RangeLimits(r.getLowerRangeLimit(), r.getUpperRangeLimit());
  }

  @Named("specialAlarmLimits")
  default AlarmLimits toSpecialAlarmLimits(SensorParameterRecord r) {
    return r.getLowerSpecialAlarmLimit() == null
        ? null
        : new AlarmLimits(r.getLowerSpecialAlarmLimit(), r.getUpperSpecialAlarmLimit());
  }

  // --- Embedded Sensor Parameter Mappings ---

  @Mapping(target = "lowerAlarmLimit", source = "alarmLimits.lower")
  @Mapping(target = "upperAlarmLimit", source = "alarmLimits.upper")
  @Mapping(target = "lowerRangeLimit", source = "rangeLimits.lower")
  @Mapping(target = "upperRangeLimit", source = "rangeLimits.upper")
  @Mapping(target = "lowerSpecialAlarmLimit", source = "specialAlarmLimits.lower")
  @Mapping(target = "upperSpecialAlarmLimit", source = "specialAlarmLimits.upper")
  @Mapping(target = "formulaId", source = "formula.id")
  @Mapping(target = "typeId", source = "type.id")
  @Mapping(target = "sensorId", ignore = true)
  @Mapping(target = "deletedAt", ignore = true)
  SensorParameterRecord toParameterRecord(SensorParameter domain);

  // formulaId/typeId are deliberately left for the caller to set explicitly (from the
  // found-or-created Formula/SensorType records) - the domain SensorParameter's own
  // formula.id/type.id are never populated by the write path (the frontend only ever sends a
  // formula expression / type name, not an id), so mapping them here would just overwrite the
  // fetched record's real, still-correct foreign keys with null.
  @Mapping(target = "lowerAlarmLimit", source = "alarmLimits.lower")
  @Mapping(target = "upperAlarmLimit", source = "alarmLimits.upper")
  @Mapping(target = "lowerRangeLimit", source = "rangeLimits.lower")
  @Mapping(target = "upperRangeLimit", source = "rangeLimits.upper")
  @Mapping(target = "lowerSpecialAlarmLimit", source = "specialAlarmLimits.lower")
  @Mapping(target = "upperSpecialAlarmLimit", source = "specialAlarmLimits.upper")
  @Mapping(target = "formulaId", ignore = true)
  @Mapping(target = "typeId", ignore = true)
  @Mapping(target = "sensorId", ignore = true)
  @Mapping(target = "deletedAt", ignore = true)
  void updateParameterRecordFromDomain(
      SensorParameter domain, @MappingTarget SensorParameterRecord target);

  // --- Embedded Formula and Type Sub-Object Mappings ---

  Formula toDomain(FormulasRecord formulasRecord);

  @Mapping(target = "id", source = "id")
  @Mapping(target = "expression", source = "expression")
  @Mapping(target = "version", source = "version")
  FormulasRecord toRecord(Formula domain);

  SensorType toDomain(SensorTypesRecord typesRecord);

  SensorTypesRecord toRecord(SensorType domain);
}
