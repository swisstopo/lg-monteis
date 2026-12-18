package ch.swisstopo.monteis.core.modules.experiment.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.tables.ExperimentOrganisation.EXPERIMENT_ORGANISATION;
import static ch.swisstopo.monteis.core.jooq.generated.tables.ExperimentOwner.EXPERIMENT_OWNER;
import static ch.swisstopo.monteis.core.jooq.generated.tables.ExperimentSensor.EXPERIMENT_SENSOR;
import static ch.swisstopo.monteis.core.jooq.generated.tables.Experiments.EXPERIMENTS;
import static ch.swisstopo.monteis.core.jooq.generated.tables.Organisations.ORGANISATIONS;
import static org.junit.jupiter.api.Assertions.*;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.core.infrastructure.exception.FieldBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.InvalidPagedRequestException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.query.*;
import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport;
import ch.swisstopo.monteis.core.modules.experiment.domain.Experiment;
import ch.swisstopo.monteis.core.modules.experiment.domain.Period;
import ch.swisstopo.monteis.core.modules.sensor.domain.*;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.javers.core.Javers;
import org.jooq.DSLContext;
import org.jooq.exception.DataChangedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

/**
 * All test bodies run as admin ({@link SecurityContextTestSupport#runAsAdmin}) so that
 * repository methods aren't filtered by row-level security — these tests exercise the read/aggregation,
 * CRUD, and auditing logic itself, not RLS. See {@code RowLevelSecurityIT} for user-scoped filtering coverage.
 */
@IT
class JooqExperimentRepositoryIT {
  @Autowired private JooqExperimentRepository repository;

  @Autowired private DSLContext dsl;

  @Autowired private SensorRepository sensorRepository;

  @Autowired private Javers javers;

  // --- Existing Read & Aggregation Tests ---

  @Test
  @Transactional
  void should_return_experiment_details_without_sensors() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      UUID experimentId =
          createExperimentWithDsl(
              "Experiment Without Sensors",
              "No sensors attached",
              LocalDate.of(2024, Month.JANUARY, 1),
              LocalDate.of(2024, Month.DECEMBER, 31));

      // Act
      Experiment details = repository.getById(experimentId);

      // Assert
      assertNotNull(details);
      assertEquals(experimentId, details.getId());
      assertEquals("Experiment Without Sensors", details.getName());
      assertEquals("No sensors attached", details.getComment());
      assertEquals(LocalDate.of(2024, Month.JANUARY, 1), details.getPeriod().start());
      assertEquals(LocalDate.of(2024, Month.DECEMBER, 31), details.getPeriod().end());
      assertEquals(0, details.getSensorCount(), "Should map 0 sensors accurately");
    });
  }

  @Test
  @Transactional
  void should_return_experiment_details_with_linked_sensors() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      UUID experimentId =
          createExperimentWithDsl(
              "Experiment With Sensors",
              "Has 2 sensors",
              LocalDate.of(2024, Month.JANUARY, 1),
              LocalDate.of(2024, Month.DECEMBER, 31));

      Sensor sensor1 = createDummySensor("SENS-EXP-01", "Sensor One", "x * 2");
      Sensor sensor2 = createDummySensor("SENS-EXP-02", "Sensor Two", "x + 5");
      linkSensorToExperiment(experimentId, sensor1.getId());
      linkSensorToExperiment(experimentId, sensor2.getId());

      // Act
      Experiment details = repository.getById(experimentId);

      // Assert
      assertNotNull(details);
      assertEquals(experimentId, details.getId());
      assertEquals("Experiment With Sensors", details.getName());
      assertEquals(2, details.getSensorCount(), "Should correctly count linked sensors");
    });
  }

  @Test
  @Transactional
  void should_throw_not_found_for_nonexistent_experiment() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID randomId = UUID.randomUUID();

      // Act & Assert
      assertThrows(ObjectNotFoundException.class, () -> repository.getById(randomId));
    });
  }

  @Test
  @Transactional
  void should_throw_not_found_for_an_experiment_hidden_by_row_level_security() {
    // Arrange: exists (created as admin), but the user below has no experiment ids at all
    UUID[] hiddenId = new UUID[1];
    SecurityContextTestSupport.runAsAdmin(() ->
        hiddenId[0] =
            createExperimentWithDsl(
                "Hidden Experiment",
                "Not assigned to the user",
                LocalDate.of(2024, Month.JANUARY, 1),
                LocalDate.of(2024, Month.DECEMBER, 31)));

    SecurityContextTestSupport.runAsUser(
        List.of(),
        () ->
            // Act & Assert: same outcome as a random id (BR4.11)
            assertThrows(ObjectNotFoundException.class, () -> repository.getById(hiddenId[0])));
  }

  @Test
  @Transactional
  void should_accept_a_visible_experiment_without_loading_it() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID experimentId =
          createExperimentWithDsl(
              "Visible Experiment",
              null,
              LocalDate.of(2024, Month.JANUARY, 1),
              LocalDate.of(2024, Month.DECEMBER, 31));

      assertDoesNotThrow(() -> repository.requireVisible(experimentId));
    });
  }

  @Test
  @Transactional
  void should_not_accept_an_unknown_experiment_as_visible() {
    UUID unknownId = UUID.randomUUID();
    SecurityContextTestSupport.runAsAdmin(() ->
        assertThrows(ObjectNotFoundException.class, () -> repository.requireVisible(unknownId)));
  }

  @Test
  @Transactional
  void should_not_accept_an_experiment_hidden_by_row_level_security_as_visible() {
    UUID hiddenId =
        SecurityContextTestSupport.callAsAdmin(() ->
            createExperimentWithDsl(
                "Hidden From Visibility Check",
                null,
                LocalDate.of(2024, Month.JANUARY, 1),
                LocalDate.of(2024, Month.DECEMBER, 31)));

    SecurityContextTestSupport.runAsUser(
        List.of(),
        () ->
            assertThrows(ObjectNotFoundException.class, () -> repository.requireVisible(hiddenId)));
  }

  @Test
  @Transactional
  void should_accept_a_writable_experiment() {
    UUID experimentId =
        SecurityContextTestSupport.callAsAdmin(() -> createWritableCheckExperiment());

    SecurityContextTestSupport.runAsUser(
        List.of(experimentId),
        List.of(experimentId),
        () -> assertDoesNotThrow(() -> repository.requireWritable(experimentId)));
  }

  @Test
  @Transactional
  void should_forbid_a_readable_experiment_the_caller_may_not_write() {
    UUID experimentId =
        SecurityContextTestSupport.callAsAdmin(() -> createWritableCheckExperiment());

    SecurityContextTestSupport.runAsUser(
        List.of(experimentId),
        () ->
            assertThrows(
                AccessDeniedException.class, () -> repository.requireWritable(experimentId)));
  }

  private UUID createWritableCheckExperiment() {
    return createExperimentWithDsl(
        "Writable Check " + UUID.randomUUID(),
        null,
        LocalDate.of(2024, Month.JANUARY, 1),
        LocalDate.of(2024, Month.DECEMBER, 31));
  }

  @Test
  @Transactional
  void should_find_all_experiments_sorted_by_name() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      createExperimentWithDsl(
          "Zebra Experiment",
          "Comment Z",
          LocalDate.of(2024, Month.JANUARY, 1),
          LocalDate.of(2024, Month.DECEMBER, 31));
      createExperimentWithDsl(
          "Alpha Experiment",
          "Comment A",
          LocalDate.of(2024, Month.JANUARY, 1),
          LocalDate.of(2024, Month.DECEMBER, 31));

      // Act
      List<Experiment> result = repository.findAll();

      // Assert
      List<String> namesInOrder = result.stream().map(Experiment::getName).toList();
      assertTrue(
          namesInOrder.indexOf("Alpha Experiment") < namesInOrder.indexOf("Zebra Experiment"),
          "Experiments should be sorted alphabetically by name");
    });
  }

  @Test
  @Transactional
  void should_find_every_experiment_as_writable_for_an_admin() {
    List<UUID> ids = createZebraAndAlphaAsAdmin();

    SecurityContextTestSupport.runAsAdmin(
        () -> assertTrue(idsOf(repository.findAllWritable()).containsAll(ids)));
  }

  @Test
  @Transactional
  void should_find_only_the_experiments_a_pi_may_write_sorted_by_name() {
    List<UUID> ids = createZebraAndAlphaAsAdmin();
    UUID zebra = ids.get(0);
    UUID alpha = ids.get(1);

    SecurityContextTestSupport.runAsUser(
        ids, ids, () -> assertEquals(List.of(alpha, zebra), idsOf(repository.findAllWritable())));
    SecurityContextTestSupport.runAsUser(
        ids,
        List.of(zebra),
        () -> assertEquals(List.of(zebra), idsOf(repository.findAllWritable())));
  }

  @Test
  @Transactional
  void should_find_no_writable_experiment_for_a_reader() {
    List<UUID> ids = createZebraAndAlphaAsAdmin();

    SecurityContextTestSupport.runAsUser(
        ids, () -> assertEquals(List.of(), repository.findAllWritable()));
  }

  private List<UUID> createZebraAndAlphaAsAdmin() {
    return SecurityContextTestSupport.callAsAdmin(() ->
        Stream.of("Zebra Writable", "Alpha Writable")
            .map(name ->
                createExperimentWithDsl(
                    name,
                    null,
                    LocalDate.of(2024, Month.JANUARY, 1),
                    LocalDate.of(2024, Month.DECEMBER, 31)))
            .toList());
  }

  private static List<UUID> idsOf(List<Experiment> experiments) {
    return experiments.stream().map(Experiment::getId).toList();
  }

  @Test
  @Transactional
  void should_create_experiment() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      int initialExperimentCount = dsl.fetchCount(EXPERIMENTS);
      Experiment newExperiment = buildDummyDomainExperiment("EXP-CREATE-001");

      // Act
      Experiment savedExperiment = repository.create(newExperiment);

      // Assert
      assertAll(
          () ->
              assertNotNull(
                  savedExperiment.getId(), "Experiment ID should not be null after insert"),
          () -> assertEquals("EXP-CREATE-001", savedExperiment.getName()),
          () -> assertEquals("Dummy comment", savedExperiment.getComment()));

      // Verify DB state directly: Assert the DELTA
      assertEquals(
          initialExperimentCount + 1,
          dsl.fetchCount(EXPERIMENTS),
          "Experiment count should increase by exactly 1");

      // Ultimate DB verification: Prove the exact record exists in the physical table
      boolean existsInDb =
          dsl.fetchExists(
              dsl.selectFrom(EXPERIMENTS).where(EXPERIMENTS.ID.eq(savedExperiment.getId())));
      assertTrue(existsInDb, "The newly created experiment must physically exist in the database");
    });
  }

  @Test
  @Transactional
  void should_throw_on_create_non_unique_experiment() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      Experiment uniqueExperiment = buildDummyDomainExperiment("Unique_Experiment");
      Experiment nonUniqueExperiment = buildDummyDomainExperiment("Unique_Experiment");
      repository.create(uniqueExperiment);

      // Act & Assert
      FieldBusinessValidationException exception =
          assertThrows(
              FieldBusinessValidationException.class, () -> repository.create(nonUniqueExperiment));

      assertEquals("name", exception.getField());
      assertEquals("validation.unique", exception.getMessageKey());
    });
  }

  @Test
  @Transactional
  void should_update_experiment() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      Experiment savedExperiment = repository.create(buildDummyDomainExperiment("OLD-NAME"));

      // Mutate domain object
      savedExperiment.setName("NEW-NAME");
      savedExperiment.setComment("Updated comment");

      // Act
      Experiment updatedExperiment = repository.update(savedExperiment);

      // Assert
      assertEquals("NEW-NAME", updatedExperiment.getName());
      assertEquals("Updated comment", updatedExperiment.getComment());
    });
  }

  @Test
  @Transactional
  void should_throw_on_update_duplicated_name() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      Experiment uniqueExperiment1 = buildDummyDomainExperiment("Unique_Experiment1");
      Experiment uniqueExperiment2 = buildDummyDomainExperiment("Unique_Experiment2");
      uniqueExperiment1 = repository.create(uniqueExperiment1);
      uniqueExperiment2 = repository.create(uniqueExperiment2);

      uniqueExperiment2.setName(uniqueExperiment1.getName());

      // Act & Assert
      Experiment nonUniqueExperiment = uniqueExperiment2;
      FieldBusinessValidationException exception =
          assertThrows(
              FieldBusinessValidationException.class, () -> repository.update(nonUniqueExperiment));

      assertEquals("name", exception.getField());
      assertEquals("validation.unique", exception.getMessageKey());
    });
  }

  @Test
  @Transactional
  void should_throw_not_found_on_update_of_a_deleted_experiment() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      Experiment ghostExperiment = buildDummyDomainExperiment("GHOST-EXP");
      ghostExperiment.setId(UUID.randomUUID()); // non-existent ID

      // Act & Assert
      assertThrows(ObjectNotFoundException.class, () -> repository.update(ghostExperiment));
    });
  }

  @Test
  @Transactional
  void should_throw_not_found_on_update_of_an_experiment_hidden_by_row_level_security() {
    // Arrange
    Experiment[] hidden = new Experiment[1];
    SecurityContextTestSupport.runAsAdmin(
        () -> hidden[0] = repository.create(buildDummyDomainExperiment("HIDDEN-EXP")));
    hidden[0].setComment("Should never be written");

    SecurityContextTestSupport.runAsUser(
        List.of(),
        () -> assertThrows(ObjectNotFoundException.class, () -> repository.update(hidden[0])));
  }

  @Test
  @Transactional
  void should_update_an_experiment_the_user_is_assigned_to_write() {
    // Arrange
    Experiment[] assigned = new Experiment[1];
    SecurityContextTestSupport.runAsAdmin(
        () -> assigned[0] = repository.create(buildDummyDomainExperiment("PI-EXP")));
    UUID id = assigned[0].getId();
    assigned[0].setComment("Edited by its PI");

    // Act & Assert: experiment:write on this id passes the RLS WITH CHECK
    SecurityContextTestSupport.runAsUser(
        List.of(id),
        List.of(id),
        () -> assertEquals("Edited by its PI", repository.update(assigned[0]).getComment()));
  }

  @Test
  @Transactional
  void should_stream_unaudited_experiments() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      repository.create(buildDummyDomainExperiment("UNAUDITED-EXP-1"));

      // Act
      try (Stream<Experiment> stream = repository.streamUnauditedExperiments()) {
        List<Experiment> unauditedExperiments = stream.toList();

        // Assert
        assertFalse(unauditedExperiments.isEmpty(), "Stream should not be empty");

        boolean containsOurExperiment =
            unauditedExperiments.stream().anyMatch(e -> e.getName().equals("UNAUDITED-EXP-1"));

        assertTrue(
            containsOurExperiment, "Stream should contain the newly created unaudited experiment");
      }
    });
  }

  @Test
  @Transactional
  void should_stream_unaudited_experiments_with_their_organisations() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID organisationId = createOrganisationWithDsl("Org unaudited");
      Experiment experiment = buildDummyDomainExperiment("UNAUDITED-ORG-EXP");
      experiment.setOrganisationIds(List.of(organisationId));
      repository.create(experiment);

      try (Stream<Experiment> stream = repository.streamUnauditedExperiments()) {
        Experiment streamed =
            stream.filter(e -> e.getName().equals("UNAUDITED-ORG-EXP")).findFirst().orElseThrow();

        assertEquals(List.of(organisationId), streamed.getOrganisationIds());
      }
    });
  }

  @Test
  @Transactional
  void should_exclude_audited_experiments() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      Experiment experiment = repository.create(buildDummyDomainExperiment("AUDITED-EXP-1"));

      // Commit to Javers to simulate auditing
      javers.commit("TEST_AUTHOR", experiment);

      // Act
      try (Stream<Experiment> stream = repository.streamUnauditedExperiments()) {
        List<Experiment> unauditedExperiments = stream.toList();

        // Assert
        boolean containsOurExperiment =
            unauditedExperiments.stream().anyMatch(e -> e.getName().equals("AUDITED-EXP-1"));

        assertFalse(containsOurExperiment, "Stream should NOT contain the audited experiment");
      }
    });
  }

  @Test
  @Transactional
  void should_filter_paged_experiments_by_text_contains() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      createExperimentWithDsl(
          "UniqueTextFilterName",
          "Filter test comment",
          LocalDate.of(2024, Month.JANUARY, 1),
          LocalDate.of(2024, Month.DECEMBER, 31));
      createExperimentWithDsl(
          "Other Name",
          "Other comment",
          LocalDate.of(2024, Month.JANUARY, 1),
          LocalDate.of(2024, Month.DECEMBER, 31));

      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(),
              Map.of("name", new TextFilterModel("contains", "uniquetextfilter", null)));

      // Act
      PagedResult<Experiment> result = repository.getExperiments(request);

      // Assert
      assertEquals(1, result.totalCount());
      assertEquals("UniqueTextFilterName", result.rows().getFirst().getName());
    });
  }

  @Test
  @Transactional
  void should_filter_paged_experiments_by_quick_search_across_fields_and_terms() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      Experiment matching = buildDummyDomainExperiment("QUICK-SEARCH-ALPHA", "QSA");
      matching.setComment("High alpine glacier");
      repository.create(matching);

      Experiment nonMatching = buildDummyDomainExperiment("QUICK-SEARCH-BETA", "QSB");
      nonMatching.setComment("Lowland valley");
      repository.create(nonMatching);

      PagedRequest request = new PagedRequest(0, 10, List.of(), Map.of(), "QUICK-SEARCH+alpine");

      // Act
      PagedResult<Experiment> result = repository.getExperiments(request);

      // Assert
      assertEquals(1, result.totalCount());
      assertEquals("QUICK-SEARCH-ALPHA", result.rows().getFirst().getName());
    });
  }

  @Test
  @Transactional
  void should_sort_paged_experiments_by_text_column_descending() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      // Arrange
      createExperimentWithDsl(
          "AAA_SORT_TEST",
          "Sort test A",
          LocalDate.of(2024, Month.JANUARY, 1),
          LocalDate.of(2024, Month.DECEMBER, 31));
      createExperimentWithDsl(
          "ZZZ_SORT_TEST",
          "Sort test Z",
          LocalDate.of(2024, Month.JANUARY, 1),
          LocalDate.of(2024, Month.DECEMBER, 31));

      // Scope to just our two experiments via a filter, so the sort assertion doesn't
      // depend on how many other rows happen to be seeded ahead of a fixed-size page.
      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(new SortModelItem("name", SortDirection.DESC)),
              Map.of("name", new TextFilterModel("contains", "_SORT_TEST", null)));

      // Act
      List<Experiment> rows = repository.getExperiments(request).rows();

      // Assert: among our two experiments, the Z one must come first in descending order
      int indexOfZ = indexOfExperimentName(rows, "ZZZ_SORT_TEST");
      int indexOfA = indexOfExperimentName(rows, "AAA_SORT_TEST");
      assertTrue(
          indexOfZ < indexOfA, "ZZZ_SORT_TEST should sort before AAA_SORT_TEST in DESC order");
    });
  }

  // --- Abbreviation (MON-254) ---

  @Test
  @Transactional
  void should_store_the_abbreviation_on_create_and_update() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      Experiment created =
          repository.create(buildDummyDomainExperiment("ABBREVIATION-ROUND-TRIP", "Hg-A"));
      assertEquals("Hg-A", repository.getById(created.getId()).getAbbreviation());

      created.setAbbreviation("FE");
      repository.update(created);
      assertEquals("FE", repository.getById(created.getId()).getAbbreviation());

      Experiment changed = repository.getById(created.getId());
      changed.setAbbreviation(null);
      repository.update(changed);
      assertNull(repository.getById(created.getId()).getAbbreviation());
    });
  }

  @Test
  @Transactional
  void should_reject_an_abbreviation_another_experiment_uses_in_another_case_on_create() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      repository.create(buildDummyDomainExperiment("ABBREVIATION-FIRST", "HG-A"));
      Experiment duplicate = buildDummyDomainExperiment("ABBREVIATION-SECOND", "hg-a");

      FieldBusinessValidationException exception =
          assertThrows(FieldBusinessValidationException.class, () -> repository.create(duplicate));

      assertEquals("abbreviation", exception.getField());
      assertEquals("experiment.abbreviation.validation.unique", exception.getMessageKey());
    });
  }

  @Test
  @Transactional
  void should_reject_an_abbreviation_another_experiment_uses_in_another_case_on_update() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      repository.create(buildDummyDomainExperiment("ABBREVIATION-FIRST", "HG-A"));
      Experiment second =
          repository.create(buildDummyDomainExperiment("ABBREVIATION-SECOND", "CD-A"));
      second.setAbbreviation("hg-a");

      FieldBusinessValidationException exception =
          assertThrows(FieldBusinessValidationException.class, () -> repository.update(second));

      assertEquals("abbreviation", exception.getField());
      assertEquals("experiment.abbreviation.validation.unique", exception.getMessageKey());
    });
  }

  @Test
  @Transactional
  void should_store_several_experiments_without_abbreviation() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      Experiment first = repository.create(buildDummyDomainExperiment("NO-ABBREVIATION-1"));
      Experiment second = repository.create(buildDummyDomainExperiment("NO-ABBREVIATION-2"));

      assertNull(first.getAbbreviation());
      assertNull(second.getAbbreviation());
    });
  }

  @Test
  @Transactional
  void should_filter_and_sort_paged_experiments_by_abbreviation() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      repository.create(buildDummyDomainExperiment("ABBREVIATION-SORT-A", "XQ-A"));
      repository.create(buildDummyDomainExperiment("ABBREVIATION-SORT-B", "XQ-B"));
      repository.create(buildDummyDomainExperiment("ABBREVIATION-SORT-C", "OTHER"));

      PagedRequest request =
          new PagedRequest(
              0,
              10,
              List.of(new SortModelItem("abbreviation", SortDirection.DESC)),
              Map.of("abbreviation", new TextFilterModel("contains", "xq-", null)));

      List<String> abbreviations =
          repository.getExperiments(request).rows().stream()
              .map(Experiment::getAbbreviation)
              .toList();

      assertEquals(List.of("XQ-B", "XQ-A"), abbreviations);
    });
  }

  // --- Helper Methods ---

  private int indexOfExperimentName(List<Experiment> rows, String name) {
    for (int i = 0; i < rows.size(); i++) {
      if (rows.get(i).getName().equals(name)) {
        return i;
      }
    }
    throw new AssertionError("Expected to find experiment with name " + name);
  }

  // --- Owners (MON-177) ---

  private static final UUID ALICE = UUID.fromString("a11ce43c-8733-4a5e-a389-4760cbc21984");
  private static final UUID BOB = UUID.fromString("b0bb4079-a512-492e-bec7-ede4b410397c");

  @Test
  @Transactional
  void should_replace_owners_adding_new_and_removing_missing_ones() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID experimentId = createDefaultExperiment("OWNER-REPLACE");
      repository.replaceOwners(experimentId, Set.of(ALICE));

      Experiment replaced = repository.replaceOwners(experimentId, Set.of(BOB));

      assertEquals(Set.of(BOB), replaced.getOwnerIds());
      assertEquals(Set.of(BOB), repository.getById(experimentId).getOwnerIds());
    });
  }

  @Test
  @Transactional
  void should_remove_all_owners_when_replacing_with_an_empty_set() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID experimentId = createDefaultExperiment("OWNER-CLEAR");
      repository.replaceOwners(experimentId, Set.of(ALICE, BOB));

      Experiment cleared = repository.replaceOwners(experimentId, Set.of());

      assertEquals(Set.of(), cleared.getOwnerIds());
      assertEquals(
          0, dsl.fetchCount(EXPERIMENT_OWNER, EXPERIMENT_OWNER.EXPERIMENT_ID.eq(experimentId)));
    });
  }

  @Test
  @Transactional
  void should_not_replace_owners_of_a_hidden_experiment() {
    UUID[] hiddenId = new UUID[1];
    SecurityContextTestSupport.runAsAdmin(
        () -> hiddenId[0] = createDefaultExperiment("OWNER-HIDDEN"));
    Set<UUID> owners = Set.of(ALICE);

    SecurityContextTestSupport.runAsUser(
        List.of(),
        () ->
            assertThrows(
                ObjectNotFoundException.class,
                () -> repository.replaceOwners(hiddenId[0], owners)));
    assertEquals(
        0, dsl.fetchCount(EXPERIMENT_OWNER, EXPERIMENT_OWNER.EXPERIMENT_ID.eq(hiddenId[0])));
  }

  @Test
  @Transactional
  void should_keep_owners_when_updating_the_master_data() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      Experiment created = repository.create(buildDummyDomainExperiment("OWNER-KEEP"));
      repository.replaceOwners(created.getId(), Set.of(ALICE));

      created.setComment("changed");
      Experiment updated = repository.update(created);

      assertEquals(Set.of(ALICE), updated.getOwnerIds());
    });
  }

  @Test
  @Transactional
  void should_filter_experiments_by_owner_including_experiments_without_owner() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID ofAlice = createDefaultExperiment("OWNER-FILTER-ALICE");
      UUID ofBob = createDefaultExperiment("OWNER-FILTER-BOB");
      UUID withoutOwner = createDefaultExperiment("OWNER-FILTER-NONE");
      repository.replaceOwners(ofAlice, Set.of(ALICE));
      repository.replaceOwners(ofBob, Set.of(BOB));

      Set<UUID> byAlice = idsMatchingOwnerFilter(ALICE.toString());
      Set<UUID> byAliceOrNone = idsMatchingOwnerFilter(ALICE.toString(), null);

      assertTrue(byAlice.contains(ofAlice));
      assertFalse(byAlice.contains(ofBob));
      assertFalse(byAlice.contains(withoutOwner));
      assertTrue(byAliceOrNone.containsAll(List.of(ofAlice, withoutOwner)));
      assertFalse(byAliceOrNone.contains(ofBob));
    });
  }

  @Test
  @Transactional
  void should_reject_an_owner_filter_value_that_is_not_a_user_id() {
    SecurityContextTestSupport.runAsAdmin(() ->
        assertThrows(
            InvalidPagedRequestException.class, () -> idsMatchingOwnerFilter("not-a-uuid")));
  }

  @Test
  @Transactional
  void should_reject_sorting_by_owner() {
    PagedRequest request =
        new PagedRequest(0, 10, List.of(new SortModelItem("owners", SortDirection.ASC)), Map.of());
    SecurityContextTestSupport.runAsAdmin(() ->
        assertThrows(InvalidPagedRequestException.class, () -> repository.getExperiments(request)));
  }

  private List<UUID> idsSortedBy(String colId, SortDirection direction, String namePrefix) {
    PagedRequest request =
        new PagedRequest(
            0,
            1000,
            List.of(new SortModelItem(colId, direction)),
            Map.of("name", new TextFilterModel("startsWith", namePrefix, null)));
    return repository.getExperiments(request).rows().stream().map(Experiment::getId).toList();
  }

  private Set<UUID> idsMatchingOwnerFilter(String... ownerIds) {
    PagedRequest request =
        new PagedRequest(
            0,
            1000,
            List.of(),
            Map.of("owners", new SetFilterModel("set", new HashSet<>(Arrays.asList(ownerIds)))));
    Set<UUID> ids = new HashSet<>();
    repository.getExperiments(request).rows().forEach(e -> ids.add(e.getId()));
    return ids;
  }

  private UUID createDefaultExperiment(String name) {
    return createExperimentWithDsl(
        name, null, LocalDate.of(2024, Month.JANUARY, 1), LocalDate.of(2024, Month.DECEMBER, 31));
  }

  /**
   * Helper to quickly build a valid domain Experiment for repository testing.
   */
  private Experiment buildDummyDomainExperiment(String name) {
    Period dates =
        new Period(LocalDate.of(2024, Month.JANUARY, 1), LocalDate.of(2024, Month.DECEMBER, 31));

    return new Experiment(name, dates, "Dummy comment");
  }

  private Experiment buildDummyDomainExperiment(String name, String abbreviation) {
    Experiment experiment = buildDummyDomainExperiment(name);
    experiment.setAbbreviation(abbreviation);
    return experiment;
  }

  // --- Organisations ---

  @Test
  @Transactional
  void should_filter_experiments_by_organisation_including_experiments_without_organisation() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID swisstopo = createOrganisationWithDsl("Org filter swisstopo");
      UUID eth = createOrganisationWithDsl("Org filter ETH");
      UUID ofSwisstopo = createDefaultExperiment("ORG-FILTER-SWISSTOPO");
      UUID ofEth = createDefaultExperiment("ORG-FILTER-ETH");
      UUID ofBoth = createDefaultExperiment("ORG-FILTER-BOTH");
      UUID withoutOrganisation = createDefaultExperiment("ORG-FILTER-NONE");
      linkOrganisation(ofSwisstopo, swisstopo);
      linkOrganisation(ofEth, eth);
      linkOrganisation(ofBoth, swisstopo);
      linkOrganisation(ofBoth, eth);

      PagedResult<Experiment> bySwisstopo = matchingOrganisationFilter(swisstopo.toString());
      PagedResult<Experiment> bySwisstopoOrNone =
          matchingOrganisationFilter(swisstopo.toString(), null);
      PagedResult<Experiment> byNone = matchingOrganisationFilter((String) null);

      assertEquals(Set.of(ofSwisstopo, ofBoth), idsOf(bySwisstopo));
      assertEquals(2, bySwisstopo.totalCount());
      assertEquals(Set.of(ofSwisstopo, ofBoth, withoutOrganisation), idsOf(bySwisstopoOrNone));
      assertEquals(3, bySwisstopoOrNone.totalCount());
      assertEquals(Set.of(withoutOrganisation), idsOf(byNone));
      assertEquals(1, byNone.totalCount());
    });
  }

  @Test
  @Transactional
  void should_sort_experiments_by_their_alphabetically_first_organisation() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID alpha = createOrganisationWithDsl("Org sort Alpha");
      UUID beta = createOrganisationWithDsl("Org sort Beta");
      UUID gamma = createOrganisationWithDsl("Org sort Gamma");
      UUID ofGamma = createDefaultExperiment("ORG-SORT-GAMMA");
      UUID ofBetaAndGamma = createDefaultExperiment("ORG-SORT-BETA-GAMMA");
      UUID ofAlpha = createDefaultExperiment("ORG-SORT-ALPHA");
      UUID withoutOrganisation = createDefaultExperiment("ORG-SORT-NONE");
      linkOrganisation(ofGamma, gamma);
      linkOrganisation(ofBetaAndGamma, gamma);
      linkOrganisation(ofBetaAndGamma, beta);
      linkOrganisation(ofAlpha, alpha);

      List<UUID> ascending = idsSortedBy("organisationIds", SortDirection.ASC, "ORG-SORT-");

      assertEquals(List.of(ofAlpha, ofBetaAndGamma, ofGamma, withoutOrganisation), ascending);
    });
  }

  private void linkOrganisation(UUID experimentId, UUID organisationId) {
    dsl.insertInto(EXPERIMENT_ORGANISATION)
        .set(EXPERIMENT_ORGANISATION.EXPERIMENT_ID, experimentId)
        .set(EXPERIMENT_ORGANISATION.ORGANISATION_ID, organisationId)
        .execute();
  }

  private PagedResult<Experiment> matchingOrganisationFilter(String... organisationIds) {
    PagedRequest request =
        new PagedRequest(
            0,
            1000,
            List.of(),
            Map.of(
                "name",
                new TextFilterModel("startsWith", "ORG-FILTER-", null),
                "organisationIds",
                new SetFilterModel("set", new HashSet<>(Arrays.asList(organisationIds)))));
    return repository.getExperiments(request);
  }

  private static Set<UUID> idsOf(PagedResult<Experiment> result) {
    Set<UUID> ids = new HashSet<>();
    result.rows().forEach(e -> ids.add(e.getId()));
    return ids;
  }

  @Test
  @Transactional
  void should_assign_replace_and_remove_organisations() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID first = createOrganisationWithDsl("Org assign A");
      UUID second = createOrganisationWithDsl("Org assign B");
      Experiment experiment =
          new Experiment(
              "Org assign IT",
              new Period(
                  LocalDate.of(2024, Month.JANUARY, 1), LocalDate.of(2024, Month.DECEMBER, 31)),
              null);
      experiment.setOrganisationIds(List.of(first, second, first));

      Experiment created = repository.create(experiment);

      assertEquals(List.of(first, second), created.getOrganisationIds());
      assertEquals(
          List.of(first, second), repository.getById(created.getId()).getOrganisationIds());

      created.setOrganisationIds(List.of(second));
      Experiment replaced = repository.update(created);
      assertEquals(List.of(second), repository.getById(created.getId()).getOrganisationIds());

      // the links change raised the version, so the next update starts from the saved one
      replaced.setOrganisationIds(List.of());
      repository.update(replaced);
      assertEquals(List.of(), repository.getById(created.getId()).getOrganisationIds());
    });
  }

  @Test
  @Transactional
  void should_return_the_organisations_in_the_same_order_on_save_and_read() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID first = createOrganisationWithDsl("Org order A");
      UUID second = createOrganisationWithDsl("Org order B");
      Experiment experiment = buildDummyDomainExperiment("Org order IT");
      experiment.setOrganisationIds(List.of(second, first));

      Experiment created = repository.create(experiment);

      assertEquals(
          repository.getById(created.getId()).getOrganisationIds(), created.getOrganisationIds());
    });
  }

  @Test
  @Transactional
  void should_reject_a_stale_version_when_only_the_organisations_change() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID first = createOrganisationWithDsl("Org stale A");
      UUID second = createOrganisationWithDsl("Org stale B");
      Experiment created = repository.create(buildDummyDomainExperiment("Org stale IT"));

      created.setOrganisationIds(List.of(first));
      Experiment updated = repository.update(created);

      assertEquals(created.getVersion() + 1, updated.getVersion());
      created.setOrganisationIds(List.of(second));
      assertThrows(DataChangedException.class, () -> repository.update(created));
    });
  }

  @Test
  @Transactional
  void should_return_organisations_in_the_experiment_list() {
    SecurityContextTestSupport.runAsAdmin(() -> {
      UUID organisationId = createOrganisationWithDsl("Org list IT");
      UUID experimentId =
          createExperimentWithDsl(
              "Org list experiment IT",
              null,
              LocalDate.of(2024, Month.JANUARY, 1),
              LocalDate.of(2024, Month.DECEMBER, 31));
      dsl.insertInto(EXPERIMENT_ORGANISATION)
          .set(EXPERIMENT_ORGANISATION.EXPERIMENT_ID, experimentId)
          .set(EXPERIMENT_ORGANISATION.ORGANISATION_ID, organisationId)
          .execute();

      Experiment found =
          repository.findAll().stream()
              .filter(e -> e.getId().equals(experimentId))
              .findFirst()
              .orElseThrow();

      assertEquals(List.of(organisationId), found.getOrganisationIds());
    });
  }

  private UUID createOrganisationWithDsl(String name) {
    return Objects.requireNonNull(
            dsl.insertInto(ORGANISATIONS)
                .set(ORGANISATIONS.NAME, name)
                .returning(ORGANISATIONS.ID)
                .fetchOne())
        .getId();
  }

  /**
   * Legacy helper using DSL context directly (used by read-only tests)
   */
  private UUID createExperimentWithDsl(
      String name, String comment, LocalDate start, LocalDate end) {
    return Objects.requireNonNull(
            dsl.insertInto(EXPERIMENTS)
                .set(EXPERIMENTS.NAME, name)
                .set(EXPERIMENTS.COMMENT, comment)
                .set(EXPERIMENTS.START, start)
                .set(EXPERIMENTS.END, end)
                .returning(EXPERIMENTS.ID)
                .fetchOne())
        .getId();
  }

  private void linkSensorToExperiment(UUID experimentId, UUID sensorId) {
    dsl.insertInto(EXPERIMENT_SENSOR)
        .set(EXPERIMENT_SENSOR.EXPERIMENT_ID, experimentId)
        .set(EXPERIMENT_SENSOR.SENSOR_ID, sensorId)
        .execute();
  }

  /**
   * Helper to quickly build a valid, persisted Sensor for linking to an experiment.
   */
  private Sensor createDummySensor(String dasKey, String name, String formulaExpression) {
    Formula formula = new Formula();
    formula.setExpression(formulaExpression);
    Coordinates coordinates = new Coordinates(2400d, -12007d, -1600d);
    SensorParameter parameter =
        new SensorParameter(
            null,
            name,
            null,
            new SensorType(null, "Other", null),
            Unit.METER,
            formula,
            new AlarmLimits(0.0, 100.0),
            new RangeLimits(-1000.0, 1000.0),
            false,
            null,
            null,
            false,
            null,
            true,
            null);

    Sensor sensor = new Sensor(name, dasKey, Das.SOL_EXPERTS, null, null, coordinates, true, null);
    sensor.setParameters(new ArrayList<>(List.of(parameter)));
    return sensorRepository.create(sensor);
  }
}
