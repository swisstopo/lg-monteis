package ch.swisstopo.monteis.core.modules.sensor.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.*;

import ch.swisstopo.monteis.core.infrastructure.exception.FieldBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.jooq.PagedRequestJooqTranslator;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequest;
import ch.swisstopo.monteis.core.infrastructure.query.PagedResult;
import ch.swisstopo.monteis.core.jooq.generated.tables.records.*;
import ch.swisstopo.monteis.core.modules.experiment.domain.Experiment;
import ch.swisstopo.monteis.core.modules.experiment.jooq.ExperimentJooqMapper;
import ch.swisstopo.monteis.core.modules.sensor.domain.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Stream;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectOnConditionStep;
import org.jooq.exception.DataChangedException;
import org.jooq.impl.DSL;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JooqSensorRepository implements SensorRepository {

  // Updated to match the new columns on the sensors table
  // Package-private (not private): also reused by JooqSensorCsvExportQueryRepository, so a CSV
  // export honors the exact same filter/sort semantics as the grid.
  static final Map<String, Field<?>> COLUMNS_BY_COL_ID =
      Map.ofEntries(
          Map.entry("name", SENSORS.NAME),
          Map.entry("dasSensorAlias", SENSORS.DAS_SENSOR_ALIAS),
          Map.entry("coordinates.x", SENSORS.X),
          Map.entry("coordinates.y", SENSORS.Y),
          Map.entry("coordinates.z", SENSORS.Z),
          Map.entry("active", SENSORS.ACTIVE),
          Map.entry("comment", SENSORS.COMMENT),
          Map.entry("fulcrumId", SENSORS.FULCRUM_ID),
          Map.entry("mainExperiment.name", EXPERIMENTS.NAME));

  private final DSLContext dsl;
  private final SensorJooqMapper mapper;
  private final ExperimentJooqMapper experimentMapper;

  public JooqSensorRepository(
      DSLContext dsl, SensorJooqMapper mapper, ExperimentJooqMapper experimentMapper) {
    this.dsl = dsl;
    this.mapper = mapper;
    this.experimentMapper = experimentMapper;
  }

  @Override
  @Transactional(readOnly = true)
  public PagedResult<Sensor> findPaged(PagedRequest request) {
    // Default to a deterministic order so offset-based paging stays stable across separate
    // requests (Postgres does not guarantee row order without an ORDER BY).
    PagedRequestJooqTranslator.JooqPageCriteria criteria =
        PagedRequestJooqTranslator.translate(request, COLUMNS_BY_COL_ID, SENSORS.ID.asc());

    List<Sensor> data =
        sensorsWithExperiments()
            .where(criteria.condition())
            .orderBy(criteria.sortFields())
            .limit(request.limit())
            .offset(request.offset())
            .fetch(this::toSensorWithExperiment);

    attachParameters(data);

    int totalCount =
        dsl.fetchCount(
            dsl.select(SENSORS.ID)
                .from(SENSORS)
                .leftJoin(EXPERIMENTS)
                .on(SENSORS.MAIN_EXPERIMENT.eq(EXPERIMENTS.ID))
                .where(criteria.condition()));

    return new PagedResult<>(data, totalCount);
  }

  @Override
  @Transactional
  public Sensor create(Sensor sensor) {
    SensorsRecord createdSensor = mapper.toRecord(sensor);
    dsl.attach(createdSensor);
    // Make sure the DB's DEFAULT uuidv7() always generates the sensor id
    createdSensor.touched(SENSORS.ID, false);

    if (sensor.getMainExperiment() != null) {
      createdSensor.setMainExperiment(sensor.getMainExperiment().getId());
    }

    try {
      createdSensor.insert();
    } catch (DuplicateKeyException _) {
      // sensors_das_das_sensor_alias_key: a sensor is identified on the DAS supplier's side by
      // (das, das_sensor_alias) together.
      throw dasSensorAliasConflict(sensor);
    }

    syncExperimentSensorTable(createdSensor.getId(), null, mainExperimentId(sensor));

    Sensor savedSensor = mapper.toDomain(createdSensor);
    savedSensor.setMainExperiment(hydrateMainExperiment(sensor.getMainExperiment()));
    List<SensorParameter> savedParams = new ArrayList<>();

    if (sensor.getParameters() != null) {
      for (SensorParameter p : sensor.getParameters()) {
        FormulasRecord formulaRecord =
            findOrCreateFormulaByExpression(p.getFormula().getExpression());
        SensorTypesRecord typeRecord = findOrCreateSensorTypeByName(p.getType().name());

        SensorParameterRecord paramRecord = mapper.toParameterRecord(p);
        dsl.attach(paramRecord);
        // Make sure the DB's DEFAULT uuidv7() always generates the sensor parameter id
        paramRecord.touched(SENSOR_PARAMETER.ID, false);
        paramRecord.setSensorId(createdSensor.getId());
        paramRecord.setFormulaId(formulaRecord.getId());
        paramRecord.setTypeId(typeRecord.getId());
        try {
          paramRecord.insert();
        } catch (DuplicateKeyException _) {
          // sensor_parameter_sensor_id_das_parameter_alias_key: two parameters of the same
          // sensor can't share a das_parameter_alias (different sensors may reuse one).
          throw dasParameterAliasConflict(p);
        }

        savedParams.add(mapper.toParameterDomain(paramRecord, formulaRecord, typeRecord));
      }
    }

    savedSensor.setParameters(savedParams);
    return savedSensor;
  }

  @Override
  @Transactional(readOnly = true) // required for RLS
  public List<Formula> findAllFormulas() {
    return dsl.selectFrom(FORMULAS)
        .orderBy(FORMULAS.EXPRESSION.asc()) // Clean alphabetical sorting for the UI
        .fetch(mapper::toDomain);
  }

  @Override
  @Transactional(readOnly = true) // required for RLS
  public List<SensorType> findAllTypes() {
    return dsl.selectFrom(SENSOR_TYPES)
        .orderBy(SENSOR_TYPES.NAME.asc()) // Clean alphabetical sorting for the UI
        .fetch(mapper::toDomain);
  }

  @Override
  @Transactional
  public Sensor update(Sensor sensor) {
    // fetch existing
    SensorsRecord updatedRecord =
        dsl.selectFrom(SENSORS).where(SENSORS.ID.eq(sensor.getId())).fetchOne();
    // same answer as for experiments: missing and RLS-hidden are indistinguishable (BR4.11)
    if (updatedRecord == null) {
      throw new ObjectNotFoundException(Sensor.class);
    }
    // Read before the mapper overwrites it: the join table's row for the old main experiment can
    // only be found by the id the sensor is being moved away from.
    UUID previousMainExperimentId = updatedRecord.getMainExperiment();

    // map new properties to existing
    mapper.updateRecordFromDomain(sensor, updatedRecord);
    updatedRecord.setMainExperiment(mainExperimentId(sensor));

    try {
      updatedRecord.update();
    } catch (DuplicateKeyException _) {
      throw dasSensorAliasConflict(sensor);
    }

    syncExperimentSensorTable(sensor.getId(), previousMainExperimentId, mainExperimentId(sensor));

    Sensor savedSensor = mapper.toDomain(updatedRecord);
    savedSensor.setMainExperiment(hydrateMainExperiment(sensor.getMainExperiment()));
    List<SensorParameter> savedParams = new ArrayList<>();

    // Only parameters that are not soft-deleted take part: a removed parameter stays as a row
    // (deleted_at) and the id of one sent along again does not revive it.
    Set<UUID> idsToRemove =
        new HashSet<>(
            dsl.select(SENSOR_PARAMETER.ID)
                .from(SENSOR_PARAMETER)
                .where(SENSOR_PARAMETER.SENSOR_ID.eq(sensor.getId()))
                .and(SENSOR_PARAMETER.DELETED_AT.isNull())
                .fetchSet(SENSOR_PARAMETER.ID));
    Set<UUID> idsToKeep = new HashSet<>(idsToRemove);
    if (sensor.getParameters() != null) {
      sensor.getParameters().stream()
          .map(SensorParameter::getId)
          .filter(Objects::nonNull)
          .forEach(idsToRemove::remove);
    }
    idsToKeep.removeAll(idsToRemove);

    // Soft delete, before the inserts below: the readings keep their sensor_parameter_id, and a
    // new parameter may take over the das_parameter_alias of a removed one in the same update
    // (the unique index only covers rows without deleted_at).
    if (!idsToRemove.isEmpty()) {
      dsl.update(SENSOR_PARAMETER)
          .set(SENSOR_PARAMETER.DELETED_AT, DSL.currentOffsetDateTime())
          .where(SENSOR_PARAMETER.ID.in(idsToRemove))
          .execute();
    }

    if (sensor.getParameters() != null) {
      for (SensorParameter p : sensor.getParameters()) {
        FormulasRecord formulaRecord =
            findOrCreateFormulaByExpression(p.getFormula().getExpression());
        SensorTypesRecord typeRecord = findOrCreateSensorTypeByName(p.getType().name());

        SensorParameterRecord paramRecord;
        try {
          if (p.getId() != null && idsToKeep.contains(p.getId())) {
            paramRecord =
                dsl.selectFrom(SENSOR_PARAMETER)
                    .where(SENSOR_PARAMETER.ID.eq(p.getId()))
                    .fetchOne();
            mapper.updateParameterRecordFromDomain(p, paramRecord);
            paramRecord.setFormulaId(formulaRecord.getId());
            paramRecord.setTypeId(typeRecord.getId());
            paramRecord.update();
          } else {
            paramRecord = mapper.toParameterRecord(p);
            dsl.attach(paramRecord);
            paramRecord.touched(SENSOR_PARAMETER.ID, false);
            paramRecord.setSensorId(sensor.getId());
            paramRecord.setFormulaId(formulaRecord.getId());
            paramRecord.setTypeId(typeRecord.getId());
            paramRecord.insert();
          }
        } catch (DuplicateKeyException _) {
          // two parameters of the same sensor can't share a das_parameter_alias (different sensors
          // may reuse one).
          throw dasParameterAliasConflict(p);
        }

        savedParams.add(mapper.toParameterDomain(paramRecord, formulaRecord, typeRecord));
      }
    }

    savedSensor.setParameters(savedParams);
    return savedSensor;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Sensor> findById(UUID id) {
    return fetchById(id);
  }

  private Optional<Sensor> fetchById(UUID id) {
    Optional<Sensor> sensorOpt =
        sensorsWithExperiments()
            .where(SENSORS.ID.eq(id))
            .fetchOptional(this::toSensorWithExperiment);

    sensorOpt.ifPresent(sensor ->
        sensor.setParameters(
            fetchParametersBySensorIds(List.of(sensor.getId()))
                .getOrDefault(sensor.getId(), new ArrayList<>())));

    return sensorOpt;
  }

  @Override
  @Transactional(readOnly = true)
  public void requireVisible(UUID id) {
    if (!dsl.fetchExists(SENSORS, SENSORS.ID.eq(id))) {
      throw new ObjectNotFoundException(Sensor.class);
    }
  }

  // same function as the sensor_documents insert policy: flag, check and policy can't drift
  @Override
  @Transactional(readOnly = true)
  public boolean canWriteAnExperimentOf(UUID id) {
    return dsl.select(DSL.function("can_write_an_experiment_of_sensor", Boolean.class, DSL.val(id)))
        .fetchSingle()
        .value1();
  }

  @Override
  @Transactional(readOnly = true)
  public List<Sensor> findAllWithFulcrumIdAmong(Collection<UUID> ids) {
    return findAllWithFulcrumIdWhere(SENSORS.ID.in(ids));
  }

  @Override
  @Transactional(readOnly = true)
  public List<Sensor> findAllWithFulcrumId() {
    return findAllWithFulcrumIdWhere(DSL.noCondition());
  }

  private List<Sensor> findAllWithFulcrumIdWhere(Condition condition) {
    List<Sensor> sensors =
        sensorsWithExperiments()
            .where(SENSORS.FULCRUM_ID.isNotNull().and(condition))
            .fetch(this::toSensorWithExperiment);
    attachParameters(sensors);
    return sensors;
  }

  @Override
  @Transactional
  public Sensor updateSensorFulcrumMetadata(
      UUID sensorId, int version, SensorFulcrumMetadata metadata, OffsetDateTime refreshedAt) {
    // not via update(): that rewrites every column and the experiment memberships
    int updated =
        dsl.update(SENSORS)
            .set(SENSORS.NAME, metadata.name())
            .set(SENSORS.X, metadata.coordinates().x())
            .set(SENSORS.Y, metadata.coordinates().y())
            .set(SENSORS.Z, metadata.coordinates().z())
            .set(SENSORS.LAST_FULCRUM_REFRESH_AT, refreshedAt)
            .set(SENSORS.VERSION, SENSORS.VERSION.plus(1))
            .where(SENSORS.ID.eq(sensorId))
            .and(SENSORS.VERSION.eq(version))
            .execute();
    if (updated == 0) {
      throw new DataChangedException("Database record has been changed");
    }
    return fetchById(sensorId).orElseThrow(() -> new ObjectNotFoundException(Sensor.class));
  }

  @Override
  @Transactional
  public void markFulcrumRefreshed(Collection<UUID> sensorIds, OffsetDateTime refreshedAt) {
    if (sensorIds.isEmpty()) {
      return;
    }
    dsl.update(SENSORS)
        .set(SENSORS.LAST_FULCRUM_REFRESH_AT, refreshedAt)
        .where(SENSORS.ID.in(sensorIds))
        .and(SENSORS.FULCRUM_ID.isNotNull())
        .execute();
  }

  /**
   * Mirrors {@code sensors.main_experiment} into the {@code experiment_sensor} join table, which is
   * what {@code can_access_sensor()} (row-level security) and the experiments grid's sensor count
   * read. Without this a sensor written through the API has no membership row at all: invisible to
   * every user without all-experiment access, and never counted on its experiment.
   *
   * <p>Only the sensor's own main-experiment row is touched: the previous one is deleted and the
   * new one inserted. Rows for any other experiment stay - the join table is many-to-many, and a
   * membership this write knows nothing about must not be revoked by it.
   *
   * @param previousExperimentId the main experiment the sensor had before this write, {@code null}
   *     on create or when it had none
   * @param mainExperimentId the main experiment the sensor has after this write, {@code null} when
   *     it was removed
   */
  private void syncExperimentSensorTable(
      UUID sensorId, UUID previousExperimentId, UUID mainExperimentId) {
    if (previousExperimentId != null && !previousExperimentId.equals(mainExperimentId)) {
      dsl.deleteFrom(EXPERIMENT_SENSOR)
          .where(EXPERIMENT_SENSOR.SENSOR_ID.eq(sensorId))
          .and(EXPERIMENT_SENSOR.EXPERIMENT_ID.eq(previousExperimentId))
          .execute();
    }

    if (mainExperimentId != null) {
      // onConflictDoNothing: the row can already be there when an unchanged main experiment is
      // saved again, or when the sensor was linked to it by other means.
      dsl.insertInto(EXPERIMENT_SENSOR)
          .set(EXPERIMENT_SENSOR.EXPERIMENT_ID, mainExperimentId)
          .set(EXPERIMENT_SENSOR.SENSOR_ID, sensorId)
          .onConflictDoNothing()
          .execute();
    }
  }

  private static UUID mainExperimentId(Sensor sensor) {
    return sensor.getMainExperiment() != null ? sensor.getMainExperiment().getId() : null;
  }

  private FormulasRecord findOrCreateFormulaByExpression(String expression) {
    // Attempt to insert. If it already exists, do nothing
    dsl.insertInto(FORMULAS)
        .set(FORMULAS.EXPRESSION, expression)
        .onConflict(FORMULAS.EXPRESSION)
        .doNothing()
        .execute();

    // Now we can safely fetch it, knowing it definitively exists
    return dsl.selectFrom(FORMULAS).where(FORMULAS.EXPRESSION.eq(expression)).fetchOne();
  }

  private SensorTypesRecord findOrCreateSensorTypeByName(String name) {
    // Attempt to insert. If it already exists, do nothing
    dsl.insertInto(SENSOR_TYPES)
        .set(SENSOR_TYPES.NAME, name)
        .onConflict(SENSOR_TYPES.NAME)
        .doNothing()
        .execute();

    // Now we can safely fetch it, knowing it definitively exists
    return dsl.selectFrom(SENSOR_TYPES).where(SENSOR_TYPES.NAME.eq(name)).fetchOne();
  }

  @Override
  @Transactional
  public Stream<Sensor> streamUnauditedSensors() {
    List<Sensor> data =
        sensorsWithExperiments()
            .whereNotExists(
                dsl.selectOne()
                    .from(DSL.table("jv_global_id"))
                    .where(
                        // JaVers stores IDs as their JSON representation, so a UUID id is stored
                        // double-quoted (e.g. "01a2..."). Compare as text instead of casting
                        // local_id to
                        // uuid, which fails on those surrounding quotes.
                        DSL.field("local_id")
                            .eq(
                                DSL.concat(
                                    DSL.inline("\""),
                                    SENSORS.ID.cast(String.class),
                                    DSL.inline("\""))))
                    // Ensure this matches your JaVers @TypeName or class name!
                    .and(DSL.field("type_name").eq(Sensor.JAVERS_TYPE)))
            .fetch(this::toSensorWithExperiment);

    attachParameters(data);

    return data.stream();
  }

  @Override
  @Transactional(readOnly = true)
  public Stream<Sensor> streamAllSensors() {
    List<Sensor> data = sensorsWithExperiments().fetch(this::toSensorWithExperiment);
    attachParameters(data);
    return data.stream();
  }

  // Default to a plain left join on the experiments table; callers add their own where/order/etc.
  private SelectOnConditionStep<Record> sensorsWithExperiments() {
    return dsl.select(SENSORS.fields())
        .select(EXPERIMENTS.fields())
        .from(SENSORS)
        .leftJoin(EXPERIMENTS)
        .on(SENSORS.MAIN_EXPERIMENT.eq(EXPERIMENTS.ID));
  }

  private Sensor toSensorWithExperiment(Record r) {
    Sensor sensor = mapper.toDomain(r.into(SENSORS));
    ExperimentsRecord expRecord = r.into(EXPERIMENTS);
    if (expRecord.getId() != null) {
      sensor.setMainExperiment(experimentMapper.toDomain(expRecord));
    }
    return sensor;
  }

  // Re-fetch the fully-hydrated Experiment (with its period)
  private Experiment hydrateMainExperiment(Experiment mainExperimentShell) {
    if (mainExperimentShell == null) {
      return null;
    }
    ExperimentsRecord expRecord =
        dsl.selectFrom(EXPERIMENTS)
            .where(EXPERIMENTS.ID.eq(mainExperimentShell.getId()))
            .fetchOne();
    return expRecord != null ? experimentMapper.toDomain(expRecord) : null;
  }

  private void attachParameters(List<Sensor> sensors) {
    if (sensors.isEmpty()) {
      return;
    }
    List<UUID> sensorIds = sensors.stream().map(Sensor::getId).toList();
    Map<UUID, List<SensorParameter>> paramsMap = fetchParametersBySensorIds(sensorIds);
    sensors.forEach(s -> s.setParameters(paramsMap.getOrDefault(s.getId(), new ArrayList<>())));
  }

  private Map<UUID, List<SensorParameter>> fetchParametersBySensorIds(Collection<UUID> sensorIds) {
    return dsl.select(SENSOR_PARAMETER.fields())
        .select(FORMULAS.fields())
        .select(SENSOR_TYPES.fields())
        .from(SENSOR_PARAMETER)
        .join(FORMULAS)
        .on(SENSOR_PARAMETER.FORMULA_ID.eq(FORMULAS.ID))
        .join(SENSOR_TYPES)
        .on(SENSOR_PARAMETER.TYPE_ID.eq(SENSOR_TYPES.ID))
        .where(SENSOR_PARAMETER.SENSOR_ID.in(sensorIds))
        .and(SENSOR_PARAMETER.DELETED_AT.isNull())
        .fetchGroups(
            SENSOR_PARAMETER.SENSOR_ID,
            r ->
                mapper.toParameterDomain(
                    r.into(SENSOR_PARAMETER), r.into(FORMULAS), r.into(SENSOR_TYPES)));
  }

  private FieldBusinessValidationException dasSensorAliasConflict(Sensor sensor) {
    return dasAliasConflict("dasSensorAlias", sensor.getDasSensorAlias());
  }

  private FieldBusinessValidationException dasParameterAliasConflict(SensorParameter parameter) {
    return dasAliasConflict("dasParameterAlias", parameter.getDasParameterAlias());
  }

  private FieldBusinessValidationException dasAliasConflict(String aliasKey, String alias) {
    return new FieldBusinessValidationException(aliasKey, alias, "validation.unique", Map.of());
  }
}
