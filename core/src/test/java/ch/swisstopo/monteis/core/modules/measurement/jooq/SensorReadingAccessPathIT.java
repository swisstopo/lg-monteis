package ch.swisstopo.monteis.core.modules.measurement.jooq;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.runAsAdmin;
import static org.assertj.core.api.Assertions.assertThat;

import ch.swisstopo.monteis.core.CoreApplication;
import ch.swisstopo.monteis.core.infrastructure.query.DateFilterModel;
import ch.swisstopo.monteis.core.infrastructure.query.FilterModelItem;
import ch.swisstopo.monteis.core.infrastructure.query.NumberFilterModel;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequest;
import ch.swisstopo.monteis.core.infrastructure.query.SetFilterModel;
import ch.swisstopo.monteis.core.infrastructure.query.SortDirection;
import ch.swisstopo.monteis.core.infrastructure.query.SortModelItem;
import ch.swisstopo.monteis.core.infrastructure.query.TextFilterModel;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SeedData;
import ch.swisstopo.monteis.core.jooq.generated.tables.SensorReading;
import ch.swisstopo.monteis.core.modules.notification.jooq.ParameterAlarmRowQueryRepository;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaStaticInitializer;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.ExecuteListenerProvider;
import org.jooq.Field;
import org.jooq.Query;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassVisitor;
import org.springframework.asm.FieldVisitor;
import org.springframework.asm.Handle;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.SpringAsmInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Guards the only protection of the readings (see "Sensor readings: read access" in {@code
 * db/schema/V1__baseline.sql}): {@code sensor_reading} has no row-level security and core may read
 * all of it, so core must read readings only through the parameters it can see. Every query of core
 * on {@code sensor_reading} has to start from {@code sensor_parameter}, whose policy {@code
 * sensor_parameter_read} filters by {@code can_access_sensor}, filter {@code deleted_at IS NULL}
 * and reach the readings only by {@code sensor_parameter_id = sensor_parameter.id}.
 *
 * <p>The test checks what PostgreSQL will actually do, not how the jOOQ code looks: it records the
 * SQL of every read path of core on {@code sensor_reading} (with a jOOQ listener while the real
 * repositories run), plans each statement as core and fails unless every scan of {@code
 * sensor_reading} or one of its chunks sits below a node that
 *
 * <ul>
 *   <li>joins it with a scan of {@code sensor_parameter} that carries the policy filter ({@code
 *       can_access_sensor}) and {@code deleted_at IS NULL} (or uses a partial index with that
 *       predicate),
 *   <li>with a join type that does not keep readings without a parameter row (inner, semi, or the
 *       readings on the nullable side of an outer join, as with {@code LEFT JOIN LATERAL}), or runs
 *       the readings as a subplan of that parameter scan,
 *   <li>and ties the readings to that parameter row: {@code sensor_parameter_id = <parameter>.id}
 *       in the join or in the condition of the readings scan, or both filtered by the same constant
 *       id (PostgreSQL then drops the join condition, the join still needs the visible parameter
 *       row).
 * </ul>
 *
 * <p>{@code deleted_at IS NULL}, the tie and the constant ids count only as a top-level AND term of
 * a condition: inside an OR they do not restrict anything.
 *
 * <p>So that no query escapes the plan check:
 *
 * <ul>
 *   <li>{@link #only_the_known_classes_read_readings} fails when a new class reads {@code
 *       sensor_reading};
 *   <li>{@link #every_method_that_queries_readings_runs_in_this_test} fails when a method of core
 *       runs a query that reaches readings (also through LATEST_READINGS or a helper) but never
 *       runs in {@link #runAllReadPathsOnReadings};
 *   <li>{@link #no_plain_sql_on_readings} fails when a string constant in the compiled classes of core names {@code
 *       sensor_reading}, so every query goes through the generated jOOQ classes the two checks
 *       above see.
 * </ul>
 *
 * <p>What remains is a change to this test itself; it needs a review.
 */
@IT
@Import(SensorReadingAccessPathIT.RecordingConfig.class)
class SensorReadingAccessPathIT {

  // uuids match the seeding script (see MeasurementQueryRepositoryIT)
  private static final UUID TEMP_1_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000401");
  private static final UUID TEMP_1_SENSOR = UUID.fromString("00000000-0000-7000-8000-000000000201");

  /** Classes of core that read sensor_reading; every one of them is exercised below. */
  private static final Set<String> KNOWN_READERS =
      Set.of(
          MeasurementQueryRepository.class.getName(),
          JooqMeasurementCsvExportQueryRepository.class.getName(),
          ParameterAlarmRowQueryRepository.class.getName(),
          // defines LATEST_READINGS and DAS_KEY for the queries above, runs no query itself
          LatestReadingProjections.class.getName(),
          // maps the columns of LatestReadingProjections.LATEST_READINGS, runs no query
          SensorDetailProjection.class.getName());

  @Autowired private MeasurementQueryRepository measurementQueryRepository;
  @Autowired private JooqMeasurementCsvExportQueryRepository csvExportQueryRepository;
  @Autowired private ParameterAlarmRowQueryRepository parameterAlarmRowQueryRepository;
  @Autowired private ReadingQueryRecorder recorder;

  @Autowired
  @Qualifier("database")
  private PostgreSQLContainer<?> database;

  @Value("${spring.datasource.username}")
  private String coreRole;

  @Test
  void every_read_path_of_core_reads_readings_only_through_a_visible_parameter() {
    recorder.clear();
    runAllReadPathsOnReadings();
    List<String> statements = recorder.statements();
    assertThat(statements).as("statements of core on sensor_reading").isNotEmpty();

    List<String> violations = new ArrayList<>();
    for (String sql : statements) {
      for (String violation : planCheck().violations(sql)) {
        violations.add(violation + "\n    in: " + sql + "\n" + planCheck().explain(sql));
      }
    }
    assertThat(violations)
        .as(
            "scans of sensor_reading that are not reached through a visible parameter; start the"
                + " query from sensor_parameter, filter deleted_at IS NULL and join the readings"
                + " by sensor_parameter_id = sensor_parameter.id (for example"
                + " LatestReadingProjections.LATEST_READINGS)")
        .isEmpty();
  }

  @Test
  void the_check_flags_a_direct_read() {
    // one violation per chunk scan of the hypertable
    assertThat(planCheck().violations("select das_key from sensor_reading where das_key = 'x'"))
        .isNotEmpty()
        .allSatisfy(v -> assertThat(v).contains("not reached through"));
  }

  @Test
  void the_check_flags_a_read_by_parameter_id_without_the_parameter() {
    assertThat(
            planCheck()
                .violations(
                    "select \"timestamp\" from sensor_reading where sensor_parameter_id = '"
                        + TEMP_1_PARAM
                        + "'"))
        .isNotEmpty();
  }

  @Test
  void the_check_flags_a_join_without_the_soft_delete_filter() {
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_parameter sp join sensor_reading r"
                        + " on r.sensor_parameter_id = sp.id"))
        .isNotEmpty();
  }

  @Test
  void the_check_flags_readings_on_the_preserved_side_of_an_outer_join() {
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_reading r left join sensor_parameter sp"
                        + " on sp.id = r.sensor_parameter_id and sp.deleted_at is null"))
        .isNotEmpty();
  }

  @Test
  void the_check_flags_a_join_that_does_not_tie_readings_to_the_parameter() {
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_parameter sp join sensor_reading r"
                        + " on r.das_key = sp.name where sp.deleted_at is null"))
        .isNotEmpty();
  }

  @Test
  void the_check_flags_a_soft_delete_filter_that_is_or_ed_away() {
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_parameter sp join sensor_reading r"
                        + " on r.sensor_parameter_id = sp.id"
                        + " where (sp.deleted_at is null or sp.das_parameter_alias like 'x%')"))
        .isNotEmpty();
  }

  @Test
  void the_check_flags_a_tie_to_the_parameter_that_is_or_ed_away() {
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_parameter sp join sensor_reading r on"
                        + " (r.sensor_parameter_id = sp.id or r.das_key = sp.das_parameter_alias)"
                        + " where sp.deleted_at is null"))
        .isNotEmpty();
  }

  @Test
  void the_check_accepts_the_access_paths_of_core() {
    // the newest reading per parameter (LATEST_READINGS)
    assertThat(
            planCheck()
                .violations(
                    "select sp.id, l.\"timestamp\" from sensor_parameter sp left join lateral"
                        + " (select \"timestamp\" from sensor_reading where sensor_parameter_id ="
                        + " sp.id order by \"timestamp\" desc limit 1) l on true"
                        + " where sp.deleted_at is null"))
        .isEmpty();
    // one parameter by id: PostgreSQL moves the id to both sides and drops the join condition
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_parameter sp join sensor_reading r"
                        + " on r.sensor_parameter_id = sp.id where sp.id = '"
                        + TEMP_1_PARAM
                        + "' and sp.deleted_at is null"))
        .isEmpty();
    // several parameters by id
    assertThat(
            planCheck()
                .violations(
                    "select r.\"timestamp\" from sensor_parameter sp join sensor_reading r"
                        + " on r.sensor_parameter_id = sp.id where sp.id in ('"
                        + TEMP_1_PARAM
                        + "', '"
                        + UUID.randomUUID()
                        + "') and sp.deleted_at is null"))
        .isEmpty();
  }

  @Test
  void only_the_known_classes_read_readings() {
    Set<String> readers =
        new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .withImportOption(location -> !location.contains("/generated/"))
                .importPackagesOf(CoreApplication.class)
                .stream()
                .filter(SensorReadingAccessPathIT::readsReadings)
                .map(c -> c.getName().replaceFirst("\\$.*", ""))
                .collect(Collectors.toSet());
    assertThat(readers)
        .as(
            "classes of core that read sensor_reading; add the queries of a new one to"
                + " runAllReadPathsOnReadings() of this test")
        .containsExactlyInAnyOrderElementsOf(KNOWN_READERS);
  }

  private static boolean readsReadings(JavaClass javaClass) {
    return javaClass.getAccessesFromSelf().stream()
        .anyMatch(access -> access.getTargetOwner().isEquivalentTo(SensorReading.class));
  }

  /**
   * Every method of core that runs a query on readings must run in {@link
   * #runAllReadPathsOnReadings}, so the plan check sees all of them: a new query in a known class
   * fails here until the test runs it.
   */
  @Test
  void every_method_that_queries_readings_runs_in_this_test() {
    recorder.clear();
    runAllReadPathsOnReadings();

    Set<String> notRun = new java.util.TreeSet<>(ReadingQueries.methodsThatQueryReadings());
    notRun.removeAll(recorder.callers());

    assertThat(ReadingQueries.methodsThatQueryReadings())
        .as("methods of core that run a query on sensor_reading")
        .isNotEmpty();
    assertThat(notRun)
        .as(
            "methods of core that run a query on sensor_reading but never ran in"
                + " runAllReadPathsOnReadings(); call them there, so their SQL is checked")
        .isEmpty();
  }

  /**
   * Readings are read only through the generated jOOQ classes, which the other tests of this class
   * see: no string constant in the compiled classes of core may name sensor_reading (plain SQL,
   * {@code DSL.table("...")}, {@code DSL.sql(...)}). The generated jOOQ classes are excluded, they
   * name the table on purpose.
   */
  @Test
  void no_plain_sql_on_readings() throws IOException {
    List<Path> classFiles;
    try (var files = Files.walk(Path.of("target/classes"))) {
      classFiles =
          files
              .filter(f -> f.toString().endsWith(".class"))
              .filter(f -> !f.toString().contains("/generated/"))
              .toList();
    }
    assertThat(classFiles).as("compiled classes of core").isNotEmpty();

    List<String> hits = new ArrayList<>();
    for (Path file : classFiles) {
      try (InputStream classFile = Files.newInputStream(file)) {
        for (String constant : StringConstants.of(classFile)) {
          if (PLAIN_SQL_ON_READINGS.matcher(constant).find()) {
            hits.add(file + ": \"" + constant + "\"");
          }
        }
      }
    }
    assertThat(hits)
        .as("string constants in core that name sensor_reading; use the generated SENSOR_READING")
        .isEmpty();
  }

  @Test
  void conjuncts_are_the_top_level_and_terms_of_a_condition() {
    assertThat(
            Conjuncts.of(
                "((sp.deleted_at IS NULL) AND ((sp.name)::text = 'a AND (b'::text)"
                    + " AND ((r.das_key = 'x'::text) OR (r.sensor_parameter_id = sp.id)))"))
        .containsExactly(
            "sp.deleted_at IS NULL",
            "(sp.name)::text = 'a AND (b'::text",
            "(r.das_key = 'x'::text) OR (r.sensor_parameter_id = sp.id)");
    assertThat(Conjuncts.of("")).isEmpty();
  }

  @Test
  void the_plain_sql_check_finds_constants_but_not_comments() throws IOException {
    Set<String> constants;
    try (InputStream classFile =
        SensorReadingAccessPathIT.class.getResourceAsStream(
            "SensorReadingAccessPathIT$PlainSqlExamples.class")) {
      constants = StringConstants.of(classFile);
    }
    assertThat(constants)
        .filteredOn(c -> PLAIN_SQL_ON_READINGS.matcher(c).find())
        .containsExactlyInAnyOrder(
            "select * from sensor_reading",
            "select 1 from public.SENSOR_READING",
            "SELECT 1 FROM sensor_reading\n",
            // the constant part of "..." + where, \u0001 marks the argument
            "select 1 from sensor_reading where \u0001");
  }

  /** Compiled only for {@link #the_plain_sql_check_finds_constants_but_not_comments}. */
  @SuppressWarnings("unused")
  static final class PlainSqlExamples {

    // reads sensor_reading
    /* sensor_reading */
    static final String CONSTANT = "select * from sensor_reading";

    String literal() {
      return "select 1 from public.SENSOR_READING";
    }

    String textBlock() {
      return """
      SELECT 1 FROM sensor_reading
      """;
    }

    String concatenated(String where) {
      return "select 1 from sensor_reading where " + where;
    }

    String otherTable() {
      return "sensor_reading_archive";
    }
  }

  /**
   * Runs every query of core that reads sensor_reading: the measurement table with every column as
   * sort (both directions) and as filter, with its trend, the CSV export, the chart, the sensor
   * detail and the notification overview. Results do not matter here, only the SQL.
   */
  private void runAllReadPathsOnReadings() {
    Map<String, Field<?>> columns = MeasurementQueryRepository.MEASUREMENT_COLUMNS_BY_COL_ID;
    List<PagedRequest> requests = new ArrayList<>();
    requests.add(new PagedRequest(0, 100, List.of(), Map.of()));
    columns.forEach((colId, field) -> {
      for (SortDirection direction : SortDirection.values()) {
        requests.add(
            new PagedRequest(0, 100, List.of(new SortModelItem(colId, direction)), Map.of()));
      }
      requests.add(new PagedRequest(0, 100, List.of(), Map.of(colId, filterFor(field))));
    });

    runAsAdmin(() -> {
      for (PagedRequest request : requests) {
        measurementQueryRepository.findPaged(request);
        try {
          csvExportQueryRepository.writeCsvUnlessTooManyRows(
              new PagedRequest(0, 50_000, request.sortModel(), request.filterModel()),
              new StringWriter());
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
      measurementQueryRepository.findChartData(
          TEMP_1_PARAM, OffsetDateTime.now().minusDays(10), OffsetDateTime.now());
      measurementQueryRepository.findBucketedChartData(
          TEMP_1_PARAM,
          OffsetDateTime.now().minusDays(10),
          OffsetDateTime.now(),
          Duration.ofMinutes(30));
      measurementQueryRepository.findSensorDetail(TEMP_1_SENSOR, LocalDate.now());
      parameterAlarmRowQueryRepository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA);
      parameterAlarmRowQueryRepository.findCloselyMonitoredParameters();
    });
  }

  /** One filter of the type ag-grid sends for a column of this Java type. */
  private static FilterModelItem filterFor(Field<?> field) {
    Class<?> type = field.getType();
    if (String.class.equals(type)) {
      return new TextFilterModel("contains", "x", null);
    }
    if (Number.class.isAssignableFrom(type)) {
      return new NumberFilterModel("greaterThan", 1.0, null);
    }
    if (OffsetDateTime.class.equals(type)) {
      return new DateFilterModel("lessThan", "2024-01-01", null);
    }
    return new SetFilterModel("set", Set.of("x"));
  }

  private PlanCheck planCheck() {
    return new PlanCheck(database, coreRole);
  }

  /** Plans a statement as the core role and returns the scans of readings that are not guarded. */
  static final class PlanCheck {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PostgreSQLContainer<?> database;
    private final String coreRole;

    PlanCheck(PostgreSQLContainer<?> database, String coreRole) {
      this.database = database;
      this.coreRole = coreRole;
    }

    List<String> violations(String sql) {
      return asCore((statement, catalog) -> {
        try (ResultSet plan = statement.executeQuery("EXPLAIN (VERBOSE, FORMAT JSON) " + sql)) {
          plan.next();
          JsonNode root = JSON.readTree(plan.getString(1)).get(0).get("Plan");
          return new PlanWalk(root, catalog).violations();
        }
      });
    }

    /** The plan as text, for the message of a failing assertion. */
    String explain(String sql) {
      return asCore((statement, catalog) -> {
        StringBuilder text = new StringBuilder("plan as core:\n");
        try (ResultSet plan = statement.executeQuery("EXPLAIN (VERBOSE) " + sql)) {
          while (plan.next()) {
            text.append(plan.getString(1)).append('\n');
          }
        }
        return text.toString();
      });
    }

    private interface PlanAction<T> {
      T apply(Statement statement, Catalog catalog) throws SQLException;
    }

    private <T> T asCore(PlanAction<T> action) {
      try (Connection connection =
          DriverManager.getConnection(
              database.getJdbcUrl(), database.getUsername(), database.getPassword())) {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
          Catalog catalog = Catalog.read(statement);
          statement.execute("SET LOCAL ROLE \"" + coreRole.replace("\"", "\"\"") + "\"");
          statement.execute(
              "SELECT set_config('app.read_all_experiments', 'true', true),"
                  + " set_config('app.write_all_experiments', 'false', true),"
                  + " set_config('app.read_experiment_ids', '', true),"
                  + " set_config('app.write_experiment_ids', '', true)");
          return action.apply(statement, catalog);
        } finally {
          connection.rollback();
        }
      } catch (SQLException e) {
        throw new IllegalStateException("cannot plan", e);
      }
    }
  }

  /**
   * What the plan walk needs to know about the schema: the chunks of sensor_reading (for example
   * _hyper_1_53_chunk) and the partial indexes of sensor_parameter that imply deleted_at IS NULL
   * (PostgreSQL leaves that condition out of the plan when it uses one of them).
   */
  private record Catalog(Pattern chunk, Set<String> activeParameterIndexes) {

    static Catalog read(Statement statement) throws SQLException {
      Pattern chunk;
      try (ResultSet id =
          statement.executeQuery(
              "SELECT id FROM _timescaledb_catalog.hypertable WHERE table_name ="
                  + " 'sensor_reading'")) {
        id.next();
        chunk = Pattern.compile("_hyper_" + id.getInt(1) + "_\\d+_chunk");
      }
      Set<String> indexes = new HashSet<>();
      try (ResultSet rs =
          statement.executeQuery(
              "SELECT indexname FROM pg_indexes WHERE tablename = 'sensor_parameter'"
                  + " AND indexdef LIKE '%WHERE (deleted_at IS NULL)'")) {
        while (rs.next()) {
          indexes.add(rs.getString(1));
        }
      }
      return new Catalog(chunk, indexes);
    }
  }

  private static final class PlanWalk {

    private static final List<String> CONDITIONS =
        List.of(
            "Filter",
            "Join Filter",
            "Hash Cond",
            "Merge Cond",
            "Index Cond",
            "Recheck Cond",
            "TID Cond",
            "One-Time Filter");

    /** An optional table qualifier of a column in a plan condition, for example {@code sp.}. */
    private static final String QUALIFIER = "(?:\"?\\w+\"?\\.)?";

    private static final Pattern READING_ID_CONSTANT =
        Pattern.compile(QUALIFIER + "sensor_parameter_id = '([0-9a-f-]{36})'::uuid");

    private static final Pattern NOT_DELETED = Pattern.compile(QUALIFIER + "deleted_at IS NULL");

    private final Map<JsonNode, JsonNode> parents = new IdentityHashMap<>();
    private final List<JsonNode> nodes = new ArrayList<>();
    private final Catalog catalog;

    PlanWalk(JsonNode root, Catalog catalog) {
      this.catalog = catalog;
      index(root, null);
    }

    private void index(JsonNode node, JsonNode parent) {
      nodes.add(node);
      parents.put(node, parent);
      for (JsonNode child : node.path("Plans")) {
        index(child, node);
      }
    }

    List<String> violations() {
      Set<String> violations = new LinkedHashSet<>();
      for (JsonNode scan : nodes) {
        if (readsReadings(scan) && !guarded(scan)) {
          violations.add(
              "scan of sensor_reading not reached through a visible parameter: "
                  + text(scan, "Node Type")
                  + " on "
                  + text(scan, "Relation Name")
                  + " "
                  + text(scan, "Alias"));
        }
      }
      return List.copyOf(violations);
    }

    private boolean readsReadings(JsonNode node) {
      String relation = text(node, "Relation Name");
      return "sensor_reading".equals(relation) || catalog.chunk().matcher(relation).matches();
    }

    /** Walks up from the scan and looks for a node that ties it to a visible parameter row. */
    private boolean guarded(JsonNode scan) {
      Set<String> readingIdConstants = readingIdConstants(scan);
      JsonNode child = scan;
      for (JsonNode node = parents.get(child); node != null; node = parents.get(node)) {
        if (guards(node, child, scan, readingIdConstants)) {
          return true;
        }
        child = node;
      }
      return false;
    }

    private boolean guards(
        JsonNode node, JsonNode readingSide, JsonNode scan, Set<String> readingIdConstants) {
      String relationship = text(readingSide, "Parent Relationship");
      // the readings run as a subplan of a node (correlated subquery): the node is the other side
      if ("SubPlan".equals(relationship) || "InitPlan".equals(relationship)) {
        return ties(visibleParameterScansIn(node, readingSide), node, scan, readingIdConstants);
      }
      // a join: the two sides are its Outer and Inner children (it may have subplans besides)
      if (!node.has("Join Type") || !Set.of("Outer", "Inner").contains(relationship)) {
        return false;
      }
      if (!keepsOnlyMatchedReadings(text(node, "Join Type"), relationship)) {
        return false;
      }
      String otherSide = "Outer".equals(relationship) ? "Inner" : "Outer";
      for (JsonNode other : node.path("Plans")) {
        if (otherSide.equals(text(other, "Parent Relationship"))
            && ties(visibleParameterScansIn(other, null), node, scan, readingIdConstants)) {
          return true;
        }
      }
      return false;
    }

    /** Whether the join drops readings that have no matching row on the other side. */
    private static boolean keepsOnlyMatchedReadings(String joinType, String readingSide) {
      return switch (joinType) {
        case "Inner", "Semi", "Right Semi" -> true;
        case "Left" -> "Inner".equals(readingSide);
        case "Right" -> "Outer".equals(readingSide);
        default -> false;
      };
    }

    /**
     * Whether the readings are tied to one of the parameter scans: by a condition {@code
     * sensor_parameter_id = <parameter>.id} on the path from the join down to the scan (or in the
     * join itself), or by the same constant id on both sides.
     */
    private boolean ties(
        List<JsonNode> parameterScans, JsonNode join, JsonNode scan, Set<String> constants) {
      for (JsonNode parameterScan : parameterScans) {
        String alias = Pattern.quote(text(parameterScan, "Alias"));
        Pattern link =
            Pattern.compile(
                QUALIFIER
                    + "sensor_parameter_id = \"?"
                    + alias
                    + "\"?\\.id|\"?"
                    + alias
                    + "\"?\\.id = "
                    + QUALIFIER
                    + "sensor_parameter_id");
        if (conjunctsOnPath(join, scan).stream().anyMatch(c -> link.matcher(c).matches())) {
          return true;
        }
        if (!constants.isEmpty()
            && parameterIdConstants(parameterScan, alias).containsAll(constants)) {
          return true;
        }
      }
      return false;
    }

    /**
     * The top-level AND terms of the conditions of the join and of every node from the join down to
     * the scan, inclusive.
     */
    private List<String> conjunctsOnPath(JsonNode join, JsonNode scan) {
      List<String> conjuncts = new ArrayList<>();
      for (JsonNode node = scan; node != null; node = parents.get(node)) {
        conjuncts.addAll(conjunctsOf(node));
        if (node == join) {
          break;
        }
      }
      // a ChunkAppend reads the chunks in child scans that carry the index condition
      for (JsonNode child : scan.path("Plans")) {
        conjuncts.addAll(conjunctsOf(child));
      }
      return conjuncts;
    }

    /** The top-level AND terms of all conditions of a node. */
    private static List<String> conjunctsOf(JsonNode node) {
      List<String> conjuncts = new ArrayList<>();
      for (String condition : CONDITIONS) {
        conjuncts.addAll(Conjuncts.of(text(node, condition)));
      }
      return conjuncts;
    }

    private static Set<String> readingIdConstants(JsonNode scan) {
      Set<String> constants = new HashSet<>();
      List<JsonNode> scans = new ArrayList<>(List.of(scan));
      scan.path("Plans").forEach(scans::add);
      for (JsonNode node : scans) {
        for (String conjunct : conjunctsOf(node)) {
          Matcher m = READING_ID_CONSTANT.matcher(conjunct);
          if (m.matches()) {
            constants.add(m.group(1));
          }
        }
      }
      return constants;
    }

    private static Set<String> parameterIdConstants(JsonNode parameterScan, String alias) {
      Pattern id = Pattern.compile("\"?" + alias + "\"?\\.id = '([0-9a-f-]{36})'::uuid");
      Set<String> constants = new HashSet<>();
      for (String conjunct : conjunctsOf(parameterScan)) {
        Matcher m = id.matcher(conjunct);
        if (m.matches()) {
          constants.add(m.group(1));
        }
      }
      return constants;
    }

    /**
     * Scans of sensor_parameter in the subtree (without the excluded child) that carry the policy
     * filter and the soft-delete filter, the latter as a condition or through a partial index.
     */
    private List<JsonNode> visibleParameterScansIn(JsonNode root, JsonNode excluded) {
      List<JsonNode> scans = new ArrayList<>();
      collectVisibleParameterScans(root, excluded, scans);
      return scans;
    }

    private void collectVisibleParameterScans(
        JsonNode node, JsonNode excluded, List<JsonNode> scans) {
      if (node == excluded) {
        return;
      }
      if ("sensor_parameter".equals(text(node, "Relation Name"))) {
        String conditions =
            CONDITIONS.stream().map(c -> text(node, c)).collect(Collectors.joining(" "));
        // PostgreSQL always ANDs the policy to the query's own conditions, so its presence is
        // enough; the soft-delete filter comes from core and must be a term of its own
        boolean policy = conditions.contains("can_access_sensor(");
        boolean active =
            conjunctsOf(node).stream().anyMatch(c -> NOT_DELETED.matcher(c).matches())
                || catalog.activeParameterIndexes().contains(text(node, "Index Name"));
        if (policy && active) {
          scans.add(node);
        }
      }
      for (JsonNode child : node.path("Plans")) {
        collectVisibleParameterScans(child, excluded, scans);
      }
    }

    private static String text(JsonNode node, String field) {
      JsonNode value = node.get(field);
      return value == null || value.isNull() ? "" : value.asString();
    }
  }

  /**
   * Splits a condition of a plan into its top-level AND terms, without outer parentheses: {@code
   * ((a = b) AND ((c) OR (d)))} gives {@code a = b} and {@code (c) OR (d)}. A term that contains
   * an OR stays whole, so a pattern that must match a term entirely does not match it.
   */
  static final class Conjuncts {

    private Conjuncts() {}

    static List<String> of(String condition) {
      List<String> conjuncts = new ArrayList<>();
      collect(condition.strip(), conjuncts);
      return conjuncts;
    }

    private static void collect(String condition, List<String> conjuncts) {
      String term = stripOuterParentheses(condition);
      if (term.isEmpty()) {
        return;
      }
      List<String> parts = splitTopLevelAnd(term);
      if (parts.size() == 1) {
        conjuncts.add(term);
        return;
      }
      parts.forEach(part -> collect(part, conjuncts));
    }

    private static String stripOuterParentheses(String condition) {
      String term = condition.strip();
      while (term.startsWith("(") && closingParenthesis(term, 0) == term.length() - 1) {
        term = term.substring(1, term.length() - 1).strip();
      }
      return term;
    }

    /** The index of the parenthesis that closes the one at {@code open}, or -1. */
    private static int closingParenthesis(String text, int open) {
      int depth = 0;
      boolean quoted = false;
      for (int i = open; i < text.length(); i++) {
        char c = text.charAt(i);
        if (c == '\'') {
          quoted = !quoted;
        } else if (!quoted && c == '(') {
          depth++;
        } else if (!quoted && c == ')' && --depth == 0) {
          return i;
        }
      }
      return -1;
    }

    private static List<String> splitTopLevelAnd(String term) {
      List<String> parts = new ArrayList<>();
      int depth = 0;
      boolean quoted = false;
      int start = 0;
      for (int i = 0; i < term.length(); i++) {
        char c = term.charAt(i);
        if (c == '\'') {
          quoted = !quoted;
        } else if (!quoted && c == '(') {
          depth++;
        } else if (!quoted && c == ')') {
          depth--;
        } else if (!quoted && depth == 0 && term.startsWith(" AND ", i)) {
          parts.add(term.substring(start, i));
          start = i + " AND ".length();
          i = start - 1;
        }
      }
      parts.add(term.substring(start));
      return parts;
    }
  }

  private static final Pattern PLAIN_SQL_ON_READINGS =
      Pattern.compile("(?i)(?<![\\w])sensor_reading(?![\\w])");

  /**
   * The string constants of a compiled class: literals and text blocks the code loads, the values
   * of constant fields and the constant parts of string concatenations. The compiler has already
   * dropped the comments and resolved escapes and text blocks.
   */
  static final class StringConstants {

    private StringConstants() {}

    static Set<String> of(InputStream classFile) throws IOException {
      Set<String> constants = new LinkedHashSet<>();
      MethodVisitor methodConstants =
          new MethodVisitor(SpringAsmInfo.ASM_VERSION) {
            @Override
            public void visitLdcInsn(Object value) {
              if (value instanceof String constant) {
                constants.add(constant);
              }
            }

            /** "a" + x compiles to a call of StringConcatFactory whose recipe holds "a". */
            @Override
            public void visitInvokeDynamicInsn(
                String name, String descriptor, Handle bootstrap, Object... arguments) {
              for (Object argument : arguments) {
                if (argument instanceof String constant) {
                  constants.add(constant);
                }
              }
            }
          };
      ClassVisitor classConstants =
          new ClassVisitor(SpringAsmInfo.ASM_VERSION) {
            @Override
            public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
              if (value instanceof String constant) {
                constants.add(constant);
              }
              return null;
            }

            @Override
            public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
              return methodConstants;
            }
          };
      new ClassReader(classFile)
          .accept(classConstants, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
      return constants;
    }
  }

  /**
   * The methods of core that run a query on readings, as {@code Class#method}: methods that reach
   * readings and call a jOOQ method that executes a query. A method reaches readings when it
   * accesses the generated SensorReading, a static field whose initializer reaches readings (for
   * example LATEST_READINGS or MeasurementQueryRepository.JOINED_FROM), or a method of core that
   * reaches readings (so a helper that only builds the query counts for its caller too).
   */
  static final class ReadingQueries {

    private static final Pattern EXECUTES =
        Pattern.compile("fetch.*|execute|executeAsync|stream|iterator|collect|forEach|spliterator");

    private ReadingQueries() {}

    static Set<String> methodsThatQueryReadings() {
      var classes =
          new ClassFileImporter()
              .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
              .withImportOption(location -> !location.contains("/generated/"))
              .importPackagesOf(CoreApplication.class);

      Set<String> reaching = new HashSet<>();
      Set<String> reachingClasses = new HashSet<>();
      boolean changed = true;
      while (changed) {
        changed = false;
        for (JavaClass javaClass : classes) {
          for (JavaCodeUnit unit : javaClass.getCodeUnits()) {
            String key = key(unit.getOwner().getName(), unit.getName());
            if (reaching.contains(key)) {
              continue;
            }
            boolean reaches =
                unit.getAccessesFromSelf().stream()
                    .anyMatch(access -> reachesReadings(access, reaching, reachingClasses));
            if (reaches) {
              reaching.add(key);
              if (unit instanceof JavaStaticInitializer) {
                reachingClasses.add(className(unit.getOwner().getName()));
              }
              changed = true;
            }
          }
        }
      }

      Set<String> querying = new HashSet<>();
      for (JavaClass javaClass : classes) {
        for (JavaCodeUnit unit : javaClass.getCodeUnits()) {
          String key = key(unit.getOwner().getName(), unit.getName());
          if (reaching.contains(key)
              && !(unit instanceof JavaStaticInitializer)
              && unit.getMethodCallsFromSelf().stream().anyMatch(ReadingQueries::executes)) {
            querying.add(key);
          }
        }
      }
      return querying;
    }

    private static boolean reachesReadings(
        JavaAccess<?> access, Set<String> reaching, Set<String> reachingClasses) {
      JavaClass owner = access.getTargetOwner();
      if (owner.isEquivalentTo(SensorReading.class)) {
        return true;
      }
      if (!owner.getPackageName().startsWith(CoreApplication.class.getPackageName())) {
        return false;
      }
      if (access instanceof JavaFieldAccess fieldAccess) {
        // static fields are set by the static initializer, so they reach readings when it does
        boolean isStatic =
            fieldAccess
                .getTarget()
                .resolveMember()
                .map(f -> f.getModifiers().contains(JavaModifier.STATIC))
                .orElse(false);
        return isStatic && reachingClasses.contains(className(owner.getName()));
      }
      return reaching.contains(key(owner.getName(), access.getTarget().getName()));
    }

    private static boolean executes(JavaMethodCall call) {
      return call.getTargetOwner().getPackageName().startsWith("org.jooq")
          && EXECUTES.matcher(call.getTarget().getName()).matches();
    }

    /** Class#method, with inner and proxy classes folded into their class and lambdas into their method. */
    static String key(String className, String methodName) {
      return className(className) + "#" + methodName.replaceFirst("^lambda\\$(.*)\\$\\d+$", "$1");
    }

    private static String className(String name) {
      return name.replaceFirst("\\$.*", "");
    }
  }

  /** Records the SQL of every statement on sensor_reading, with the values inlined. */
  static final class ReadingQueryRecorder implements ExecuteListener {

    private static final Pattern READS_READINGS = Pattern.compile("\"sensor_reading\"");

    private final Set<String> statements = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Set<String> callers = Collections.synchronizedSet(new HashSet<>());

    @Override
    public void executeStart(ExecuteContext ctx) {
      Query query = ctx.query();
      if (query == null) {
        return;
      }
      String sql = DSL.using(ctx.configuration()).renderInlined(query);
      if (READS_READINGS.matcher(sql).find()) {
        statements.add(sql);
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
          if (frame.getClassName().startsWith(CoreApplication.class.getPackageName())) {
            callers.add(ReadingQueries.key(frame.getClassName(), frame.getMethodName()));
          }
        }
      }
    }

    void clear() {
      statements.clear();
      callers.clear();
    }

    /** The methods of core (Class#method) on the stack of a statement on sensor_reading. */
    Set<String> callers() {
      synchronized (callers) {
        return Set.copyOf(callers);
      }
    }

    List<String> statements() {
      synchronized (statements) {
        return List.copyOf(statements);
      }
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class RecordingConfig {

    @Bean
    ReadingQueryRecorder readingQueryRecorder() {
      return new ReadingQueryRecorder();
    }

    @Bean
    ExecuteListenerProvider readingQueryRecorderProvider(ReadingQueryRecorder recorder) {
      return new DefaultExecuteListenerProvider(recorder);
    }
  }
}
