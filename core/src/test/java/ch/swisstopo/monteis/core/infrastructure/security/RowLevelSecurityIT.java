package ch.swisstopo.monteis.core.infrastructure.security;

import static ch.swisstopo.monteis.core.jooq.generated.tables.ExperimentOrganisation.EXPERIMENT_ORGANISATION;
import static ch.swisstopo.monteis.core.jooq.generated.tables.ExperimentOwner.EXPERIMENT_OWNER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.Experiments.EXPERIMENTS;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorParameter.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReading.SENSOR_READING;
import static ch.swisstopo.monteis.core.jooq.generated.tables.Sensors.SENSORS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport;
import ch.swisstopo.monteis.core.jooq.generated.routines.CanAccessExperiment;
import ch.swisstopo.monteis.core.jooq.generated.routines.CanAccessSensor;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Transactional;

/**
 * End-to-end verification of row-level security against the dev seed data
 * ({@code db/seed/R__seed_dev_data.sql}): sensor codes encode experiment membership after the
 * hyphen — experiment 1 is linked to sensors {@code TEMP-1} and {@code PRESS-1&2}; experiment 2 is
 * linked to {@code PRESS-1&2}, {@code DISP-2}, and {@code FLOW-2}; {@code FLOW-Admin} is linked to
 * no experiment at all, so only admins can ever see it. Readings
 * (same seed file) exist for every seeded sensor. Users must only
 * see sensors and readings linked to an experiment on their (mocked) JWT; admins see everything;
 * an unbound context must fail closed.
 */
@IT
// counts every seeded row, so it needs a database no other class has written to
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class RowLevelSecurityIT {

  // Fixed IDs from db/seed/R__seed_dev_data.sql: "Mont Terri Alpha" and "Mont Terri Beta".
  private static final UUID EXPERIMENT_ALPHA =
      UUID.fromString("00000000-0000-7000-8000-000000000301");
  private static final UUID EXPERIMENT_BETA =
      UUID.fromString("00000000-0000-7000-8000-000000000302");
  // "swisstopo" from the same seed
  private static final UUID ORGANISATION_SWISSTOPO =
      UUID.fromString("00000000-0000-7000-8000-000000000501");

  @Autowired private DSLContext dsl;

  @Test
  @Transactional
  void user_scoped_to_experiment_one_sees_only_its_sensors_and_readings() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA),
        () -> {
          assertEquals(
              12,
              dsl.fetchCount(SENSORS),
              "Experiment 1 has exactly 12 linked sensors (2 fixed + 10 bulk)");
          assertEquals(
              Set.of("SOL_EXPERTS__TEMP-1__temperature", "SOL_EXPERTS__PRESS-1&2__pressure"),
              fetchVisibleSensorCodes());
        });
  }

  @Test
  @Transactional
  void user_scoped_to_experiment_two_sees_only_its_sensors_and_readings() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_BETA),
        () -> {
          assertEquals(3, dsl.fetchCount(SENSORS), "Experiment 2 has exactly 3 linked sensors");
          assertEquals(
              Set.of(
                  "SOL_EXPERTS__PRESS-1&2__pressure",
                  "SOL_EXPERTS__DISP-2__displacement",
                  "SOL_EXPERTS__FLOW-2__flow"),
              fetchVisibleSensorCodes());
        });
  }

  @Test
  @Transactional
  void user_with_no_experiment_membership_sees_nothing() {
    SecurityContextTestSupport.runAsUser(
        List.of(),
        () -> {
          assertEquals(0, dsl.fetchCount(SENSORS));
          assertEquals(0, dsl.fetchCount(EXPERIMENTS));
          assertEquals(Set.of(), fetchVisibleSensorCodes());
        });
  }

  @Test
  @Transactional
  void admin_sees_every_sensor_experiment_and_reading() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      assertEquals(15, dsl.fetchCount(SENSORS), "Admin should see all seeded sensors");
      assertEquals(9, dsl.fetchCount(EXPERIMENTS), "Admin should see all seeded experiments");
      assertEquals(
          Set.of(
              "SOL_EXPERTS__TEMP-1__temperature",
              "SOL_EXPERTS__PRESS-1&2__pressure",
              "SOL_EXPERTS__DISP-2__displacement",
              "SOL_EXPERTS__FLOW-2__flow",
              "SOL_EXPERTS__FLOW-Admin__flow"),
          fetchVisibleSensorCodes(),
          "Admin should see every seeded reading's sensor code");
    });
  }

  @Test
  @Transactional
  void unbound_security_context_fails_closed() {
    // No SecurityContextTestSupport wrapping at all — the fail-closed default applies.
    assertEquals(0, dsl.fetchCount(SENSORS), "Unbound context must see zero sensors");
    assertEquals(0, dsl.fetchCount(EXPERIMENTS), "Unbound context must see zero experiments");
    assertEquals(Set.of(), fetchVisibleSensorCodes(), "Unbound context must see zero readings");
  }

  @Test
  @Transactional
  void can_access_functions_do_not_error_on_a_null_target_id() {
    // A null sensor/experiment id can never actually reach these functions in practice (ids are
    // NOT NULL columns), but the RLS policies call them for every row, so a null argument must
    // resolve to "no access" rather than raise a SQL error and take the whole query down with it.
    SecurityContextTestSupport.runAsAdmin(() -> {
      // can_read_all_experiments() short-circuits the OR, so a null target id is irrelevant
      // for admins.
      assertEquals(Boolean.TRUE, callCanAccessSensor(null));
      assertEquals(Boolean.TRUE, callCanAccessExperiment(null));
    });

    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA),
        () -> {
          // Non-admin: "target_id = ANY(...)" with a null target evaluates to SQL NULL, not
          // TRUE - never grants access, and critically never throws.
          Boolean sensorAccess = callCanAccessSensor(null);
          Boolean experimentAccess = callCanAccessExperiment(null);
          assertNotEquals(Boolean.TRUE, sensorAccess);
          assertNotEquals(Boolean.TRUE, experimentAccess);
        });
  }

  @Test
  @Transactional
  void scoped_editor_may_update_only_the_experiments_it_may_write() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA, EXPERIMENT_BETA),
        List.of(EXPERIMENT_ALPHA),
        () -> {
          assertEquals(1, renameExperiment(EXPERIMENT_ALPHA, "Mont Terri Alpha renamed"));
          assertEquals(
              "Mont Terri Alpha renamed",
              dsl.select(EXPERIMENTS.NAME)
                  .from(EXPERIMENTS)
                  .where(EXPERIMENTS.ID.eq(EXPERIMENT_ALPHA))
                  .fetchOne(EXPERIMENTS.NAME));

          // Beta is readable but not writable: the WITH CHECK of experiments_update raises
          // SQLSTATE 42501 instead of silently updating 0 rows. This aborts the transaction, so it
          // must be the last statement of the test.
          assertThrows(
              PermissionDeniedDataAccessException.class,
              () -> renameExperiment(EXPERIMENT_BETA, "Mont Terri Beta renamed"));
        });
  }

  @Test
  @Transactional
  void read_only_user_may_not_update_a_readable_experiment() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA),
        () ->
            assertThrows(
                PermissionDeniedDataAccessException.class,
                () -> renameExperiment(EXPERIMENT_ALPHA, "Mont Terri Alpha renamed")));
  }

  @Test
  @Transactional
  void read_only_user_may_not_link_an_organisation_to_a_readable_experiment() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA),
        () -> {
          var link =
              dsl.insertInto(EXPERIMENT_ORGANISATION)
                  .set(EXPERIMENT_ORGANISATION.EXPERIMENT_ID, EXPERIMENT_ALPHA)
                  .set(EXPERIMENT_ORGANISATION.ORGANISATION_ID, ORGANISATION_SWISSTOPO);
          assertThrows(PermissionDeniedDataAccessException.class, link::execute);
        });
  }

  @Test
  @Transactional
  void system_context_sees_every_sensor_and_experiment() {
    SystemSecurityContext.runAsSystem(() -> {
      assertEquals(15, dsl.fetchCount(SENSORS), "System context should see all seeded sensors");
      assertEquals(
          9, dsl.fetchCount(EXPERIMENTS), "System context should see all seeded experiments");
    });
  }

  @Test
  @Transactional
  void system_context_may_update_an_experiment() {
    // system context = experiment:write:all, RLS no longer guards background job writes (MON-196
    // R4)
    SystemSecurityContext.runAsSystem(
        () -> assertEquals(1, renameExperiment(EXPERIMENT_ALPHA, "Mont Terri Alpha renamed")));
  }

  @Test
  @Transactional
  void legacy_setting_names_do_not_grant_access() {
    SecurityContextTestSupport.runAsUser(
        List.of(),
        () -> {
          // app.read_all, app.write_all and app.user_experiment_ids are the setting names of the
          // former meta DB. The provider only overwrites the four current settings on every
          // statement, so the old ones set here stay in effect for the rest of the transaction.
          dsl.fetch(
              "SELECT set_config('app.read_all', 'true', true),"
                  + " set_config('app.write_all', 'true', true),"
                  + " set_config('app.user_experiment_ids', ?, true)",
              EXPERIMENT_ALPHA.toString());

          assertEquals(0, dsl.fetchCount(EXPERIMENTS));
          assertEquals(0, dsl.fetchCount(SENSORS));
        });
  }

  @Test
  @Transactional
  void only_the_all_experiments_variants_of_the_read_all_and_write_all_functions_exist() {
    // can_read_all and can_write_all are the function names of the former meta DB
    assertEquals(0, countFunctions("can_read_all", "can_write_all"));
    assertEquals(2, countFunctions("can_read_all_experiments", "can_write_all_experiments"));
  }

  private int renameExperiment(UUID experimentId, String name) {
    return dsl.update(EXPERIMENTS)
        .set(EXPERIMENTS.NAME, name)
        .where(EXPERIMENTS.ID.eq(experimentId))
        .execute();
  }

  private int countFunctions(String... names) {
    return dsl.fetchCount(
        DSL.table(DSL.name("pg_catalog", "pg_proc")),
        DSL.field(DSL.name("proname"), String.class).in(names));
  }

  private Boolean callCanAccessSensor(UUID targetSensorId) {
    CanAccessSensor routine = new CanAccessSensor();
    routine.setTargetSensorId(targetSensorId);
    routine.execute(dsl.configuration());
    return routine.getReturnValue();
  }

  private Boolean callCanAccessExperiment(UUID targetExperimentId) {
    CanAccessExperiment routine = new CanAccessExperiment();
    routine.setTargetExperimentId(targetExperimentId);
    routine.execute(dsl.configuration());
    return routine.getReturnValue();
  }

  private Set<String> fetchVisibleSensorCodes() {
    // core reads readings only through sensor_parameter (see "Sensor readings: read access" in
    // db/schema/V1__baseline.sql), so this is exactly what core can see
    return dsl.selectDistinct(SENSOR_READING.DAS_KEY)
        .from(SENSOR_PARAMETER)
        .join(SENSOR_READING)
        .on(SENSOR_READING.SENSOR_PARAMETER_ID.eq(SENSOR_PARAMETER.ID))
        .where(SENSOR_PARAMETER.DELETED_AT.isNull())
        .fetchSet(SENSOR_READING.DAS_KEY);
  }

  // seed: alice is the only owner, of Alpha
  private static final UUID ALICE = UUID.fromString("a11ce43c-8733-4a5e-a389-4760cbc21984");

  @Test
  @Transactional
  void owners_are_visible_only_to_readers_of_their_experiment() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA), () -> assertEquals(1, dsl.fetchCount(EXPERIMENT_OWNER)));
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_BETA), () -> assertEquals(0, dsl.fetchCount(EXPERIMENT_OWNER)));
  }

  @Test
  @Transactional
  void read_only_user_may_not_assign_an_owner() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_BETA),
        () -> {
          var insertOwner =
              dsl.insertInto(EXPERIMENT_OWNER)
                  .set(EXPERIMENT_OWNER.EXPERIMENT_ID, EXPERIMENT_BETA)
                  .set(EXPERIMENT_OWNER.USER_ID, ALICE);
          assertThrows(PermissionDeniedDataAccessException.class, insertOwner::execute);
        });
  }

  @Test
  @Transactional
  void read_only_user_may_not_remove_an_owner() {
    SecurityContextTestSupport.runAsUser(
        List.of(EXPERIMENT_ALPHA),
        () ->
            assertEquals(
                0,
                dsl.deleteFrom(EXPERIMENT_OWNER)
                    .where(EXPERIMENT_OWNER.EXPERIMENT_ID.eq(EXPERIMENT_ALPHA))
                    .execute(),
                "the delete policy filters the rows instead of raising"));
    SecurityContextTestSupport.runAsAdmin(() ->
        assertEquals(
            1,
            dsl.fetchCount(EXPERIMENT_OWNER, EXPERIMENT_OWNER.EXPERIMENT_ID.eq(EXPERIMENT_ALPHA))));
  }
}
