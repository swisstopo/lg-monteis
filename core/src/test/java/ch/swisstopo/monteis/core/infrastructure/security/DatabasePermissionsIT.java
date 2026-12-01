package ch.swisstopo.monteis.core.infrastructure.security;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.SENSOR_PARAMETER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured.SENSOR_READING_SECURED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport;
import ch.swisstopo.monteis.core.itconfig.SeedData;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The grants of the merged database (MON-250) and the filter of {@code sensor_reading_secured}.
 * There is no row-level security on the hypertable {@code sensor_reading}: only the missing grant
 * keeps {@code core} away from it and from its chunks, so a drifting grant, or a view that
 * filters differently from the policy {@code sensor_parameter_read}, must fail here.
 */
@IT
class DatabasePermissionsIT {

  private static final String CRUD = "SELECT, INSERT, UPDATE, DELETE";
  private static final List<String> CRUD_PRIVILEGES =
      List.of("SELECT", "INSERT", "UPDATE", "DELETE");
  private static final String PERMISSION_DENIED = "42501";

  /** "FLOW-Admin", linked to no experiment; its parameter has seeded readings. */
  private static final UUID PARAMETER_WITH_READINGS =
      UUID.fromString("00000000-0000-7000-8000-000000000405");

  @Autowired private DSLContext dsl;
  @Autowired private PlatformTransactionManager transactionManager;

  @Value("${spring.datasource.url}")
  private String jdbcUrl;

  @Value("${db.flyway.user.name}")
  private String ownerUser;

  @Value("${db.flyway.user.pwd}")
  private String ownerPwd;

  @Value("${spring.datasource.username}")
  private String coreUser;

  @Value("${spring.datasource.password}")
  private String corePwd;

  @Value("${PIPELINE_DB_USER}")
  private String pipelineUser;

  @Value("${PIPELINE_DB_PWD}")
  private String pipelinePwd;

  @Test
  void should_grant_core_crud_on_every_table_except_sensor_reading() {
    List<String> tables = metadataTables();

    assertThat(tables).contains("sensors", "sensor_parameter", "experiments", "jv_snapshot");
    assertThat(tables).allSatisfy(table -> assertThat(hasAllOf(coreUser, table, CRUD)).isTrue());
  }

  @Test
  void should_grant_core_usage_and_select_on_every_sequence() {
    List<String> sequences =
        asOwner(db ->
            db.fetch("SELECT sequencename FROM pg_sequences WHERE schemaname = 'public'")
                .into(String.class));

    assertThat(sequences).isNotEmpty();
    assertThat(sequences)
        .allSatisfy(sequence ->
            assertThat(
                    ownerCheck(
                        "SELECT has_sequence_privilege(?, ?, 'USAGE')"
                            + " AND has_sequence_privilege(?, ?, 'SELECT')",
                        coreUser,
                        "public." + sequence,
                        coreUser,
                        "public." + sequence))
                .isTrue());
  }

  @Test
  void should_keep_core_away_from_sensor_reading_and_its_chunks() {
    assertThat(CRUD_PRIVILEGES)
        .allSatisfy(
            privilege -> assertThat(hasAnyOf(coreUser, "sensor_reading", privilege)).isFalse());

    List<String> chunks =
        asOwner(db ->
            db.fetch(
                    """
                    SELECT format('%I.%I', chunk_schema, chunk_name)
                    FROM timescaledb_information.chunks
                    WHERE hypertable_name = 'sensor_reading'
                    """)
                .into(String.class));
    assertThat(chunks).isNotEmpty();
    assertThat(chunks).allSatisfy(chunk -> assertThat(hasAnyOf(coreUser, chunk, CRUD)).isFalse());

    assertDenied(() -> as(coreUser, corePwd, db -> db.fetch("SELECT 1 FROM sensor_reading")));
    assertDenied(() -> as(coreUser, corePwd, db -> db.fetch("SELECT 1 FROM " + chunks.getFirst())));
  }

  @Test
  void should_let_core_only_read_the_secured_view() {
    assertThat(hasAllOf(coreUser, "sensor_reading_secured", "SELECT")).isTrue();
    assertThat(hasAnyOf(coreUser, "sensor_reading_secured", "INSERT, UPDATE, DELETE")).isFalse();

    assertDenied(() ->
        as(
            coreUser,
            corePwd,
            db -> db.execute("DELETE FROM sensor_reading_secured WHERE das_key = 'none'")));
  }

  @Test
  void should_grant_pipeline_crud_on_sensor_reading_only() {
    assertThat(hasAllOf(pipelineUser, "sensor_reading", CRUD)).isTrue();
    assertThat(hasAnyOf(pipelineUser, "sensor_reading_secured", CRUD)).isFalse();
    assertThat(metadataTables())
        .allSatisfy(table -> assertThat(hasAnyOf(pipelineUser, table, CRUD)).isFalse());

    assertDenied(
        () -> as(pipelineUser, pipelinePwd, db -> db.fetch("SELECT 1 FROM sensor_parameter")));
    assertDenied(() ->
        as(pipelineUser, pipelinePwd, db -> db.fetch("SELECT 1 FROM sensor_reading_secured")));
  }

  @Test
  void should_not_make_any_role_a_member_of_the_read_all_or_write_all_roles() {
    assertThat(List.of(ownerUser, coreUser, pipelineUser))
        .allSatisfy(role ->
            assertThat(
                    ownerCheck(
                        "SELECT pg_has_role(?, 'pg_read_all_data', 'MEMBER')"
                            + " OR pg_has_role(?, 'pg_write_all_data', 'MEMBER')",
                        role,
                        role))
                .isFalse());
  }

  @Test
  void should_return_nothing_through_the_view_without_a_context() {
    int visible =
        as(
            coreUser,
            corePwd,
            db -> db.fetchSingle("SELECT count(*) FROM sensor_reading_secured").get(0, int.class));

    assertThat(visible).isZero();
  }

  @Test
  void should_filter_the_view_exactly_like_the_policy_on_sensor_parameter() {
    Set<UUID> parametersWithReadings = parametersWithReadings();

    Set<UUID> forAdmin = SecurityContextTestSupport.callAsAdmin(this::parametersVisibleInTheView);
    assertThat(forAdmin)
        .isNotEmpty()
        .isEqualTo(
            intersection(
                SecurityContextTestSupport.callAsAdmin(this::parametersVisibleByPolicy),
                parametersWithReadings));

    SecurityContextTestSupport.runAsUser(
        List.of(SeedData.EXPERIMENT_ALPHA),
        () -> {
          Set<UUID> forAlphaReader = parametersVisibleInTheView();
          assertThat(forAlphaReader)
              .isNotEmpty()
              .isEqualTo(intersection(parametersVisibleByPolicy(), parametersWithReadings));
          assertThat(forAdmin)
              .containsAll(forAlphaReader)
              .hasSizeGreaterThan(forAlphaReader.size());
        });
  }

  @Test
  void should_never_show_readings_without_a_parameter_or_of_a_soft_deleted_parameter() {
    as(
        pipelineUser,
        pipelinePwd,
        db ->
            db.execute(
                """
                INSERT INTO sensor_reading ("timestamp", das_key, raw_value, sensor_parameter_id)
                VALUES (now(), 'permissions-it-unassigned', 1.0, NULL)
                """));
    assertThat(SecurityContextTestSupport.callAsAdmin(this::parametersVisibleInTheView))
        .contains(PARAMETER_WITH_READINGS);

    asOwner(db ->
        db.execute(
            "UPDATE sensor_parameter SET deleted_at = now() WHERE id = ?",
            PARAMETER_WITH_READINGS));

    assertThat(SecurityContextTestSupport.callAsAdmin(this::parametersVisibleInTheView))
        .doesNotContain(PARAMETER_WITH_READINGS)
        .doesNotContainNull();
    int unassignedVisible =
        SecurityContextTestSupport.callAsAdmin(() ->
            inTransaction(() ->
                dsl.fetchCount(
                    SENSOR_READING_SECURED,
                    SENSOR_READING_SECURED.DAS_KEY.eq("permissions-it-unassigned"))));
    assertThat(unassignedVisible).isZero();
  }

  private List<String> metadataTables() {
    return asOwner(db ->
        db.fetch(
                """
                SELECT tablename FROM pg_tables
                WHERE schemaname = 'public' AND tablename <> 'sensor_reading'
                """)
            .into(String.class));
  }

  private Set<UUID> parametersWithReadings() {
    return new HashSet<>(
        asOwner(db ->
            db.fetch(
                    """
                    SELECT DISTINCT sensor_parameter_id FROM sensor_reading
                    WHERE sensor_parameter_id IS NOT NULL
                    """)
                .into(UUID.class)));
  }

  private Set<UUID> parametersVisibleInTheView() {
    return inTransaction(() ->
        dsl.selectDistinct(SENSOR_READING_SECURED.SENSOR_PARAMETER_ID)
            .from(SENSOR_READING_SECURED)
            .fetchSet(SENSOR_READING_SECURED.SENSOR_PARAMETER_ID));
  }

  private Set<UUID> parametersVisibleByPolicy() {
    return inTransaction(() ->
        dsl.select(SENSOR_PARAMETER.ID)
            .from(SENSOR_PARAMETER)
            .where(SENSOR_PARAMETER.DELETED_AT.isNull())
            .fetchSet(SENSOR_PARAMETER.ID));
  }

  private static Set<UUID> intersection(Set<UUID> left, Set<UUID> right) {
    Set<UUID> result = new HashSet<>(left);
    result.retainAll(right);
    return result;
  }

  /** Direct reads need a transaction, so the row-level security context is set for them. */
  private <T> T inTransaction(Supplier<T> query) {
    return new TransactionTemplate(transactionManager).execute(_ -> query.get());
  }

  private boolean hasAllOf(String role, String table, String privileges) {
    return List.of(privileges.split(", ")).stream()
        .allMatch(privilege -> hasAnyOf(role, table, privilege));
  }

  private boolean hasAnyOf(String role, String table, String privileges) {
    return ownerCheck("SELECT has_table_privilege(?, ?, ?)", role, table, privileges);
  }

  private boolean ownerCheck(String sql, Object... bindings) {
    return asOwner(db -> db.fetchSingle(sql, bindings).get(0, Boolean.class));
  }

  private <T> T asOwner(DatabaseCall<T> call) {
    return as(ownerUser, ownerPwd, call);
  }

  private <T> T as(String user, String password, DatabaseCall<T> call) {
    try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password)) {
      return call.on(DSL.using(connection));
    } catch (SQLException e) {
      throw new IllegalStateException("Could not connect as " + user, e);
    }
  }

  private static void assertDenied(Supplier<?> statement) {
    assertThatThrownBy(statement::get)
        .isInstanceOf(DataAccessException.class)
        .extracting(e -> ((DataAccessException) e).sqlState())
        .isEqualTo(PERMISSION_DENIED);
  }

  @FunctionalInterface
  private interface DatabaseCall<T> {
    T on(DSLContext db);
  }
}
