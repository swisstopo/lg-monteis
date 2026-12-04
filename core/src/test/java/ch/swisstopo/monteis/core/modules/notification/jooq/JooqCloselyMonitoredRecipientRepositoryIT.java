package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.callAsAdmin;
import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.runAsAdmin;
import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.runAsGlobalEditor;
import static ch.swisstopo.monteis.core.itconfig.SecurityContextTestSupport.runAsUser;
import static ch.swisstopo.monteis.core.jooq.generated.Tables.CLOSELY_MONITORED_RECIPIENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ch.swisstopo.monteis.core.itconfig.IT;
import ch.swisstopo.monteis.core.itconfig.SeedData;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.transaction.annotation.Transactional;

@IT
@Transactional
class JooqCloselyMonitoredRecipientRepositoryIT {

  private static final UUID ALPHA = SeedData.EXPERIMENT_ALPHA;
  private static final UUID ANNA = UUID.randomUUID();
  private static final UUID BEN = UUID.randomUUID();

  @Autowired private JooqCloselyMonitoredRecipientRepository repository;
  @Autowired private DSLContext dsl;

  @Test
  void should_find_nobody_until_the_list_is_saved() {
    assertThat(callAsAdmin(repository::findRecipientIds)).isEmpty();
  }

  @Test
  void should_replace_the_list_as_a_whole() {
    // given
    runAsAdmin(() -> repository.replaceRecipients(Set.of(ANNA)));

    // when
    runAsAdmin(() -> repository.replaceRecipients(Set.of(BEN)));

    // then
    assertThat(callAsAdmin(repository::findRecipientIds)).isEqualTo(Set.of(BEN));
  }

  @Test
  void should_store_an_empty_list() {
    // given
    runAsAdmin(() -> repository.replaceRecipients(Set.of(ANNA, BEN)));

    // when
    runAsAdmin(() -> repository.replaceRecipients(Set.of()));

    // then
    assertThat(callAsAdmin(repository::findRecipientIds)).isEmpty();
  }

  @Test
  void should_hide_the_list_from_a_pi_and_a_reader() {
    // given
    runAsAdmin(() -> repository.replaceRecipients(Set.of(ANNA)));

    // when / then
    runAsUser(List.of(ALPHA), List.of(ALPHA), () -> assertEquals(0, countRows()));
    runAsUser(List.of(ALPHA), () -> assertEquals(0, countRows()));
  }

  @Test
  void should_block_a_pi_and_a_reader_from_adding_a_recipient() {
    runAsUser(
        List.of(ALPHA),
        List.of(ALPHA),
        () ->
            assertThrows(
                PermissionDeniedDataAccessException.class,
                () -> repository.replaceRecipients(Set.of(ANNA))));
    runAsUser(
        List.of(ALPHA),
        () ->
            assertThrows(
                PermissionDeniedDataAccessException.class,
                () -> repository.replaceRecipients(Set.of(ANNA))));
  }

  @Test
  void should_keep_the_list_when_a_pi_empties_it() {
    // given
    runAsAdmin(() -> repository.replaceRecipients(Set.of(ANNA)));

    // when
    runAsUser(List.of(ALPHA), List.of(ALPHA), () -> repository.replaceRecipients(Set.of()));

    // then
    assertThat(callAsAdmin(repository::findRecipientIds)).isEqualTo(Set.of(ANNA));
  }

  // RLS lets a global editor through, the filter chain keeps the API Monteis-Admin only
  @Test
  void should_let_a_global_editor_pass_row_level_security() {
    // when
    runAsGlobalEditor(() -> repository.replaceRecipients(Set.of(ANNA)));

    // then
    runAsGlobalEditor(() -> assertThat(repository.findRecipientIds()).isEqualTo(Set.of(ANNA)));
  }

  private int countRows() {
    return dsl.fetchCount(CLOSELY_MONITORED_RECIPIENT);
  }
}
