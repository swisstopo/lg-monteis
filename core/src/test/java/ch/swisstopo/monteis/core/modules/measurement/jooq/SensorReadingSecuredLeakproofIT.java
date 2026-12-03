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
import ch.swisstopo.monteis.core.jooq.generated.tables.SensorReadingSecured;
import ch.swisstopo.monteis.core.modules.notification.jooq.NotifyingParameterQueryRepository;
import ch.swisstopo.monteis.core.modules.overview.jooq.OverviewQueryRepository;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
 * Guards the price of the view {@code sensor_reading_secured} running without {@code
 * security_barrier} (see {@code db/schema/V1__baseline.sql} and the ADR "Eine Datenbank für
 * Metadaten und Zeitreihen" in arc42 chapter 9): PostgreSQL may then evaluate a condition of the
 * caller before the filter of the view, so every condition core puts on the view's columns must
 * be leakproof, otherwise it could see readings the filter hides (for example through an error
 * message that contains the value).
 *
 * <p>PostgreSQL itself decides which conditions are leakproof: with {@code security_barrier} on,
 * the planner moves a condition of the caller into the view only when it is leakproof, and keeps
 * every other one outside, where the plan shows it. So the test records the SQL of every read path
 * of core on the view (with a jOOQ listener while the real repositories run), plans each statement
 * once with {@code security_barrier} switched on inside a transaction that is rolled back, and
 * fails when the plan keeps a condition on the view's columns outside the view at the same query
 * level:
 *
 * <ul>
 *   <li>a filter on the view itself: a condition that is not leakproof;
 *   <li>a join condition between the view and another table: the barrier never lets those into
 *       the view, and without it PostgreSQL may evaluate them before the filter. Core joins the
 *       view only through a correlated subquery ({@code LATERAL ... WHERE sensor_parameter_id =
 *       ...}), whose condition PostgreSQL checks like a filter.
 * </ul>
 *
 * <p>Conditions above a {@code LIMIT}, an aggregate or a further subquery see only rows that have
 * passed the filter already (PostgreSQL never moves a condition below those, with or without the
 * barrier); the measurement table's filters on the newest reading are of that kind.
 *
 * <p>When a new class reads the view, {@link #only_the_known_classes_read_the_view} fails: add its
 * queries to {@link #runAllReadPathsOnTheView}.
 */
@IT
@Import(SensorReadingSecuredLeakproofIT.RecordingConfig.class)
class SensorReadingSecuredLeakproofIT {

  // uuids match the seeding script (see MeasurementQueryRepositoryIT)
  private static final UUID TEMP_1_PARAM = UUID.fromString("00000000-0000-7000-8000-000000000401");
  private static final UUID TEMP_1_SENSOR = UUID.fromString("00000000-0000-7000-8000-000000000201");

  /** Classes of core that read the view; every one of them is exercised below. */
  private static final Set<String> KNOWN_READERS =
      Set.of(
          MeasurementQueryRepository.class.getName(),
          JooqMeasurementCsvExportQueryRepository.class.getName(),
          OverviewQueryRepository.class.getName(),
          NotifyingParameterQueryRepository.class.getName(),
          // defines LATEST_READINGS and DAS_KEY for the queries above, runs no query itself
          LatestReadingProjections.class.getName(),
          // maps the columns of LatestReadingProjections.LATEST_READINGS, runs no query
          SensorDetailProjection.class.getName());

  @Autowired private MeasurementQueryRepository measurementQueryRepository;
  @Autowired private JooqMeasurementCsvExportQueryRepository csvExportQueryRepository;
  @Autowired private OverviewQueryRepository overviewQueryRepository;
  @Autowired private NotifyingParameterQueryRepository notifyingParameterQueryRepository;
  @Autowired private ViewQueryRecorder recorder;

  @Autowired
  @Qualifier("database")
  private PostgreSQLContainer<?> database;

  @Value("${spring.datasource.username}")
  private String coreRole;

  @Test
  void every_read_path_of_core_keeps_its_conditions_on_the_view_leakproof() {
    recorder.clear();
    runAllReadPathsOnTheView();
    List<String> statements = recorder.statements();
    assertThat(statements).as("statements of core on sensor_reading_secured").isNotEmpty();

    List<String> violations = new ArrayList<>();
    for (String sql : statements) {
      for (String violation : planCheck().violations(sql)) {
        violations.add(violation + "\n    in: " + sql + "\n" + planCheck().explain(sql));
      }
    }
    assertThat(violations)
        .as(
            "conditions on sensor_reading_secured that PostgreSQL could evaluate before the"
                + " filter of the view (it has no security_barrier); compare only timestamp,"
                + " IDs and das_key with leakproof operators, and reach the view through a"
                + " correlated subquery, not a join")
        .isEmpty();
  }

  @Test
  void the_check_flags_a_condition_that_is_not_leakproof() {
    assertThat(
            planCheck()
                .violations(
                    "select \"timestamp\" from sensor_reading_secured where sensor_parameter_id = '"
                        + TEMP_1_PARAM
                        + "' and lower(das_key) like '%x%'"))
        .singleElement()
        .asString()
        .contains("not leakproof", "lower");
  }

  @Test
  void the_check_flags_a_join_with_the_view() {
    String sql =
        "select r.\"timestamp\" from sensor_parameter sp join sensor_reading_secured r"
            + " on r.sensor_parameter_id = sp.id and lower(r.das_key) = lower(sp.name)";
    assertThat(planCheck().violations(sql))
        .as(() -> planCheck().explain(sql))
        .isNotEmpty()
        .anySatisfy(v -> assertThat(v).contains("join", "lower"));
  }

  @Test
  void the_check_accepts_leakproof_conditions_and_conditions_above_a_limit() {
    assertThat(
            planCheck()
                .violations(
                    "select \"timestamp\" from sensor_reading_secured where sensor_parameter_id = '"
                        + TEMP_1_PARAM
                        + "' and \"timestamp\" >= now() - interval '1 day'"
                        + " order by \"timestamp\" desc limit 1"))
        .isEmpty();
    assertThat(
            planCheck()
                .violations(
                    "select sp.id from sensor_parameter sp left join lateral (select das_key from"
                        + " sensor_reading_secured where sensor_parameter_id = sp.id order by"
                        + " \"timestamp\" desc limit 1) l on true where lower(l.das_key) like"
                        + " '%x%'"))
        .isEmpty();
  }

  @Test
  void only_the_known_classes_read_the_view() {
    Set<String> readers =
        new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .withImportOption(location -> !location.contains("/generated/"))
                .importPackagesOf(CoreApplication.class)
                .stream()
                .filter(SensorReadingSecuredLeakproofIT::readsTheView)
                .map(c -> c.getName().replaceFirst("\\$.*", ""))
                .collect(Collectors.toSet());
    assertThat(readers)
        .as(
            "classes of core that read sensor_reading_secured; add the queries of a new one to"
                + " runAllReadPathsOnTheView() of this test")
        .containsExactlyInAnyOrderElementsOf(KNOWN_READERS);
  }

  private static boolean readsTheView(JavaClass javaClass) {
    return javaClass.getAccessesFromSelf().stream()
        .anyMatch(access -> access.getTargetOwner().isEquivalentTo(SensorReadingSecured.class));
  }

  /**
   * Runs every query of core that reads the view: the measurement table with every column as sort
   * (both directions) and as filter, the CSV export, the trend, the chart, the sensor detail, the
   * overview and the notification overview. Results do not matter here, only the SQL.
   */
  private void runAllReadPathsOnTheView() {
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
      measurementQueryRepository.findSensorDetail(TEMP_1_SENSOR, LocalDate.now());
      overviewQueryRepository.fetchRecentMetrics(5);
      notifyingParameterQueryRepository.findNotifyingParametersOf(SeedData.EXPERIMENT_ALPHA);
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

  /**
   * Plans a statement as the core role with {@code security_barrier} on (rolled back afterwards)
   * and returns the conditions on the view's columns the plan keeps outside the view.
   */
  static final class PlanCheck {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Plan nodes PostgreSQL never moves a condition below, with or without the barrier. */
    private static final Set<String> BOUNDARIES =
        Set.of("Limit", "Aggregate", "WindowAgg", "Unique", "SetOp", "Group", "Recursive Union");

    private static final List<String> CONDITIONS =
        List.of(
            "Filter",
            "Join Filter",
            "Hash Cond",
            "Merge Cond",
            "Index Cond",
            "Recheck Cond",
            "TID Cond");

    private final PostgreSQLContainer<?> database;
    private final String coreRole;

    PlanCheck(PostgreSQLContainer<?> database, String coreRole) {
      this.database = database;
      this.coreRole = coreRole;
    }

    List<String> violations(String sql) {
      return withBarrier(
          sql,
          (statement, chunk) -> {
            try (ResultSet plan = statement.executeQuery("EXPLAIN (VERBOSE, FORMAT JSON) " + sql)) {
              plan.next();
              JsonNode root = JSON.readTree(plan.getString(1)).get(0).get("Plan");
              return new PlanWalk(root, chunk).violations();
            }
          });
    }

    /** The plan as text, for the message of a failing assertion. */
    String explain(String sql) {
      return withBarrier(
          sql,
          (statement, chunk) -> {
            StringBuilder text = new StringBuilder("plan with security_barrier:\n");
            try (ResultSet plan = statement.executeQuery("EXPLAIN (VERBOSE) " + sql)) {
              while (plan.next()) {
                text.append(plan.getString(1)).append('\n');
              }
            }
            return text.toString();
          });
    }

    private interface PlanAction<T> {
      T apply(Statement statement, Pattern chunk) throws SQLException;
    }

    private <T> T withBarrier(String sql, PlanAction<T> action) {
      try (Connection connection =
          DriverManager.getConnection(
              database.getJdbcUrl(), database.getUsername(), database.getPassword())) {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
          Pattern chunk = chunkPattern(statement);
          statement.execute("ALTER VIEW sensor_reading_secured SET (security_barrier = true)");
          statement.execute("SET LOCAL ROLE \"" + coreRole.replace("\"", "\"\"") + "\"");
          statement.execute(
              "SELECT set_config('app.read_all_experiments', 'true', true),"
                  + " set_config('app.write_all_experiments', 'false', true),"
                  + " set_config('app.read_experiment_ids', '', true),"
                  + " set_config('app.write_experiment_ids', '', true)");
          return action.apply(statement, chunk);
        } finally {
          connection.rollback();
        }
      } catch (SQLException e) {
        throw new IllegalStateException("cannot plan: " + sql, e);
      }
    }

    /** Chunks of the hypertable sensor_reading, for example _hyper_1_53_chunk. */
    private static Pattern chunkPattern(Statement statement) throws SQLException {
      try (ResultSet id =
          statement.executeQuery(
              "SELECT id FROM _timescaledb_catalog.hypertable WHERE table_name ="
                  + " 'sensor_reading'")) {
        id.next();
        return Pattern.compile("_hyper_" + id.getInt(1) + "_\\d+_chunk");
      }
    }
  }

  private static final class PlanWalk {

    private final Map<JsonNode, JsonNode> parents = new IdentityHashMap<>();
    private final List<JsonNode> nodes = new ArrayList<>();
    private final Pattern chunk;

    PlanWalk(JsonNode root, Pattern chunk) {
      this.chunk = chunk;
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
      Set<JsonNode> cores = Collections.newSetFromMap(new IdentityHashMap<>());
      Set<String> aliases = new LinkedHashSet<>();
      for (JsonNode scan : nodes) {
        if (readsSensorReading(scan)) {
          String alias = text(scan, "Alias");
          aliases.add(alias);
          // a chunk is read as r_1, r_2, ...; conditions above refer to the hypertable as r
          aliases.add(alias.replaceFirst("_\\d+$", ""));
          JsonNode core = viewFilterAbove(scan);
          if (core == null) {
            violations.add("reads sensor_reading without the filter of the view");
          } else {
            cores.add(core);
          }
        }
      }
      for (JsonNode core : cores) {
        checkAbove(core, aliases, violations);
      }
      return List.copyOf(violations);
    }

    private boolean readsSensorReading(JsonNode node) {
      String relation = text(node, "Relation Name");
      return "sensor_reading".equals(relation) || chunk.matcher(relation).matches();
    }

    /** The lowest node that combines the readings with the view's own sensor_parameter filter. */
    private JsonNode viewFilterAbove(JsonNode scan) {
      for (JsonNode node = scan; node != null; node = parents.get(node)) {
        if (containsViewParameterFilter(node)) {
          return node;
        }
      }
      return null;
    }

    private boolean containsViewParameterFilter(JsonNode node) {
      if ("sensor_parameter".equals(text(node, "Relation Name"))
          && text(node, "Filter").contains("can_access_sensor")) {
        return true;
      }
      for (JsonNode child : node.path("Plans")) {
        if (containsViewParameterFilter(child)) {
          return true;
        }
      }
      return false;
    }

    /**
     * Walks from the view up to the next boundary of the query level and collects the conditions
     * on the view's columns found there: a filter on the view's subquery scan (not leakproof) and
     * conditions of joins with the view.
     */
    private void checkAbove(JsonNode core, Set<String> aliases, Set<String> violations) {
      Set<String> viewAliases = new LinkedHashSet<>(aliases);
      boolean viewScanSeen = false;
      JsonNode child = core;
      for (JsonNode node = parents.get(core); node != null; node = parents.get(node)) {
        String type = text(node, "Node Type");
        if (PlanCheck.BOUNDARIES.contains(type)) {
          return;
        }
        if ("Subquery Scan".equals(type)) {
          if (viewScanSeen) {
            return;
          }
          viewScanSeen = true;
          viewAliases.add(text(node, "Alias"));
          if (node.has("Filter")) {
            violations.add("condition on the view that is not leakproof: " + text(node, "Filter"));
          }
          child = node;
          continue;
        }
        for (String condition : PlanCheck.CONDITIONS) {
          String text = text(node, condition);
          if (references(text, viewAliases)) {
            violations.add("condition of a join with the view (" + type + "): " + text);
          }
        }
        for (JsonNode sibling : node.path("Plans")) {
          if (sibling != child) {
            checkSubtree(sibling, viewAliases, violations);
          }
        }
        child = node;
      }
    }

    /** Parameterized scans on the other side of a join, for example an index condition. */
    private void checkSubtree(JsonNode node, Set<String> viewAliases, Set<String> violations) {
      for (String condition : PlanCheck.CONDITIONS) {
        String text = text(node, condition);
        if (references(text, viewAliases)) {
          violations.add(
              "condition of a join with the view (" + text(node, "Node Type") + "): " + text);
        }
      }
      for (JsonNode child : node.path("Plans")) {
        checkSubtree(child, viewAliases, violations);
      }
    }

    private static String text(JsonNode node, String field) {
      JsonNode value = node.get(field);
      return value == null || value.isNull() ? "" : value.asString();
    }

    private static boolean references(String condition, Set<String> aliases) {
      if (condition.isEmpty()) {
        return false;
      }
      for (String alias : aliases) {
        if (Pattern.compile("(?<![\\w\"])\"?" + Pattern.quote(alias) + "\"?\\.")
            .matcher(condition)
            .find()) {
          return true;
        }
      }
      return false;
    }
  }

  /** Records the SQL of every statement on the view, with the values inlined. */
  static final class ViewQueryRecorder implements ExecuteListener {

    private final Set<String> statements = Collections.synchronizedSet(new LinkedHashSet<>());

    @Override
    public void executeStart(ExecuteContext ctx) {
      Query query = ctx.query();
      if (query == null) {
        return;
      }
      String sql = DSL.using(ctx.configuration()).renderInlined(query);
      if (sql.contains("sensor_reading_secured")) {
        statements.add(sql);
      }
    }

    void clear() {
      statements.clear();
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
    ViewQueryRecorder viewQueryRecorder() {
      return new ViewQueryRecorder();
    }

    @Bean
    ExecuteListenerProvider viewQueryRecorderProvider(ViewQueryRecorder recorder) {
      return new DefaultExecuteListenerProvider(recorder);
    }
  }
}
