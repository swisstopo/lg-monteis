package ch.swisstopo.monteis.core.infrastructure.userdirectory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakAccessDeniedException;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakClient;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakGroup;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakUnavailableException;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakUser;
import ch.swisstopo.monteis.core.infrastructure.security.CurrentUserProvider;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class KeycloakUserDirectoryTest {

  private static final UUID EXPERIMENT_ID = UUID.randomUUID();
  private static final String EXPERIMENT = EXPERIMENT_ID.toString();
  private static final String READ_IDS = KeycloakUserDirectory.READ_EXPERIMENT_IDS;
  private static final String WRITE_IDS = KeycloakUserDirectory.WRITE_EXPERIMENT_IDS;
  private static final KeycloakGroup READ_GROUP =
      new KeycloakGroup("r", "/Experiments/Alpha/read", null, null);
  private static final KeycloakGroup WRITE_GROUP =
      new KeycloakGroup("rw", "/Experiments/Alpha/read + write", null, null);
  private static final String MONTEIS_ADMIN_PATH = KeycloakUserDirectory.MONTEIS_ADMIN_GROUP;
  private static final KeycloakGroup ADMIN_GROUP =
      new KeycloakGroup("admins", MONTEIS_ADMIN_PATH, null, null);
  private static final KeycloakUser ALICE =
      new KeycloakUser(UUID.randomUUID(), "Alice", "Zimmer", "alice@example.test", true);
  private static final KeycloakUser BOB =
      new KeycloakUser(UUID.randomUUID(), "Bob", "Amman", "bob@example.test", true);
  private static final KeycloakUser CARL =
      new KeycloakUser(UUID.randomUUID(), "Carl", "Christen", "carl@example.test", true);
  private static final KeycloakUser DISABLED =
      new KeycloakUser(UUID.randomUUID(), "Dan", "Disabled", null, false);

  @Mock private KeycloakClient keycloak;
  @Mock private CurrentUserProvider currentUser;
  private KeycloakUserDirectory directory;

  @BeforeEach
  void setUp() {
    directory =
        new KeycloakUserDirectory(
            keycloak, currentUser, new UserDirectoryProperties(Duration.ofMinutes(1), 100));
    Mockito.lenient().when(currentUser.currentSubject()).thenReturn(Optional.of(UUID.randomUUID()));
  }

  @Test
  void should_find_the_enabled_members_of_the_write_groups_sorted_by_name() {
    givenWriteGroupWith(ALICE, DISABLED, BOB);

    assertEquals(
        new Pis.Known(List.of(directoryUser(BOB), directoryUser(ALICE))),
        pisForReading(EXPERIMENT_ID));
  }

  @Test
  void should_have_no_pis_without_a_write_group() {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT)).willReturn(List.of());

    assertEquals(new Pis.Known(List.of()), pisForReading(EXPERIMENT_ID));
  }

  @Test
  void should_tell_a_denial_apart_from_an_unavailable_keycloak() {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT))
        .willThrow(new KeycloakAccessDeniedException("forbidden", null))
        .willThrow(new KeycloakUnavailableException("down", null));

    assertInstanceOf(Pis.AccessDenied.class, pisForReading(EXPERIMENT_ID));
    assertInstanceOf(Pis.KeycloakUnavailable.class, pisForReading(EXPERIMENT_ID));
  }

  @Test
  void should_cache_complete_answers_per_caller() {
    givenWriteGroupWith(ALICE);

    pisForReading(EXPERIMENT_ID);
    pisForReading(EXPERIMENT_ID);
    given(currentUser.currentSubject()).willReturn(Optional.of(UUID.randomUUID()));
    pisForReading(EXPERIMENT_ID);

    then(keycloak).should(times(2)).groupMembers("rw");
  }

  @Test
  void should_not_cache_a_failed_lookup() {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT))
        .willThrow(new KeycloakUnavailableException("down", null))
        .willReturn(List.of(WRITE_GROUP));
    given(keycloak.groupMembers("rw")).willReturn(List.of(ALICE));

    pisForReading(EXPERIMENT_ID);

    assertInstanceOf(Pis.Known.class, pisForReading(EXPERIMENT_ID));
  }

  @Test
  void should_ask_keycloak_again_for_a_fresh_lookup() {
    givenWriteGroupWith(ALICE);

    pisForReading(EXPERIMENT_ID);
    directory.pisForWriting(EXPERIMENT_ID);
    pisForReading(EXPERIMENT_ID);

    then(keycloak).should(times(2)).groupMembers("rw");
  }

  @Test
  void should_find_the_pis_without_asking_for_the_read_groups() {
    givenWriteGroupWith(ALICE);

    pisForReading(EXPERIMENT_ID);
    directory.pisForWriting(EXPERIMENT_ID);

    then(keycloak).should(never()).findGroupsByAttribute(READ_IDS, EXPERIMENT);
  }

  @Test
  void should_reuse_the_cached_pis_for_the_members() {
    givenWriteGroupWith(ALICE);
    givenReadGroupWith(CARL);

    pisForReading(EXPERIMENT_ID);
    directory.findMembersOf(EXPERIMENT_ID);

    then(keycloak).should(times(1)).groupMembers("rw");
    then(keycloak).should(times(1)).groupMembers("r");
  }

  @Test
  void should_not_ask_keycloak_again_in_the_same_call_once_it_is_unavailable() {
    UUID otherExperiment = UUID.randomUUID();
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT))
        .willThrow(new KeycloakUnavailableException("down", null));

    Map<UUID, Pis> pis = directory.pisForReading(List.of(EXPERIMENT_ID, otherExperiment));

    assertInstanceOf(Pis.KeycloakUnavailable.class, pis.get(otherExperiment));
    then(keycloak).should(never()).findGroupsByAttribute(WRITE_IDS, otherExperiment.toString());
  }

  @Test
  void should_not_ask_keycloak_without_a_caller() {
    given(currentUser.currentSubject()).willReturn(Optional.empty());

    assertInstanceOf(Pis.KeycloakUnavailable.class, pisForReading(EXPERIMENT_ID));
    then(keycloak).shouldHaveNoInteractions();
  }

  @Test
  void should_find_the_members_and_the_pis_among_the_enabled_group_members() {
    givenWriteGroupWith(ALICE, DISABLED);
    givenReadGroupWith(CARL, ALICE, DISABLED);

    assertEquals(
        new ExperimentMembers(List.of(directoryUser(ALICE)), List.of(directoryUser(CARL))),
        directory.findMembersOf(EXPERIMENT_ID));
  }

  @Test
  void should_find_no_members_of_an_experiment_without_groups() {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT)).willReturn(List.of());
    given(keycloak.findGroupsByAttribute(READ_IDS, EXPERIMENT)).willReturn(List.of());

    assertEquals(
        new ExperimentMembers(List.of(), List.of()), directory.findMembersOf(EXPERIMENT_ID));
  }

  @Test
  void should_cache_the_members_per_caller() {
    givenWriteGroupWith(ALICE);
    givenReadGroupWith(CARL);

    directory.findMembersOf(EXPERIMENT_ID);
    directory.findMembersOf(EXPERIMENT_ID);
    given(currentUser.currentSubject()).willReturn(Optional.of(UUID.randomUUID()));
    directory.findMembersOf(EXPERIMENT_ID);

    then(keycloak).should(times(2)).groupMembers("r");
  }

  @Test
  void should_fail_the_members_lookup_on_a_denial_or_an_unavailable_keycloak() {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT))
        .willThrow(new KeycloakAccessDeniedException("forbidden", null))
        .willThrow(new KeycloakUnavailableException("down", null));

    assertThrows(UserDirectoryDeniedException.class, () -> directory.findMembersOf(EXPERIMENT_ID));
    assertThrows(
        UserDirectoryUnavailableException.class, () -> directory.findMembersOf(EXPERIMENT_ID));
  }

  @Test
  void should_not_cache_a_failed_members_lookup() {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT))
        .willThrow(new KeycloakUnavailableException("down", null))
        .willReturn(List.of(WRITE_GROUP));
    given(keycloak.groupMembers("rw")).willReturn(List.of(ALICE));
    given(keycloak.findGroupsByAttribute(READ_IDS, EXPERIMENT)).willReturn(List.of());

    assertThrows(
        UserDirectoryUnavailableException.class, () -> directory.findMembersOf(EXPERIMENT_ID));

    assertEquals(List.of(directoryUser(ALICE)), directory.findMembersOf(EXPERIMENT_ID).pis());
  }

  @Test
  void should_not_ask_keycloak_for_members_without_a_caller() {
    given(currentUser.currentSubject()).willReturn(Optional.empty());

    assertThrows(
        UserDirectoryUnavailableException.class, () -> directory.findMembersOf(EXPERIMENT_ID));
    then(keycloak).shouldHaveNoInteractions();
  }

  @Test
  void should_find_the_enabled_monteis_admins_sorted_by_name() {
    givenMonteisAdminGroupWith(ALICE, DISABLED, BOB);

    assertEquals(List.of(directoryUser(BOB), directoryUser(ALICE)), directory.findMonteisAdmins());
    then(keycloak).should().findGroupByPath("/Monteis Admin");
  }

  @Test
  void should_deny_the_monteis_admins_without_the_group() {
    given(keycloak.findGroupByPath(MONTEIS_ADMIN_PATH)).willReturn(Optional.empty());

    assertThrows(UserDirectoryDeniedException.class, () -> directory.findMonteisAdmins());
  }

  @Test
  void should_cache_the_monteis_admins_per_caller() {
    givenMonteisAdminGroupWith(ALICE);

    directory.findMonteisAdmins();
    directory.findMonteisAdmins();
    given(currentUser.currentSubject()).willReturn(Optional.of(UUID.randomUUID()));
    directory.findMonteisAdmins();

    then(keycloak).should(times(2)).groupMembers("admins");
  }

  @Test
  void should_fail_the_monteis_admins_lookup_on_a_denial_or_an_unavailable_keycloak() {
    given(keycloak.findGroupByPath(MONTEIS_ADMIN_PATH))
        .willThrow(new KeycloakAccessDeniedException("forbidden", null))
        .willThrow(new KeycloakUnavailableException("down", null));

    assertThrows(UserDirectoryDeniedException.class, () -> directory.findMonteisAdmins());
    assertThrows(UserDirectoryUnavailableException.class, () -> directory.findMonteisAdmins());
  }

  @Test
  void should_not_ask_keycloak_for_the_monteis_admins_without_a_caller() {
    given(currentUser.currentSubject()).willReturn(Optional.empty());

    assertThrows(UserDirectoryUnavailableException.class, () -> directory.findMonteisAdmins());
    then(keycloak).shouldHaveNoInteractions();
  }

  private void givenMonteisAdminGroupWith(KeycloakUser... members) {
    given(keycloak.findGroupByPath(MONTEIS_ADMIN_PATH)).willReturn(Optional.of(ADMIN_GROUP));
    given(keycloak.groupMembers("admins")).willReturn(List.of(members));
  }

  private void givenReadGroupWith(KeycloakUser... members) {
    given(keycloak.findGroupsByAttribute(READ_IDS, EXPERIMENT)).willReturn(List.of(READ_GROUP));
    given(keycloak.groupMembers("r")).willReturn(List.of(members));
  }

  private void givenWriteGroupWith(KeycloakUser... members) {
    given(keycloak.findGroupsByAttribute(WRITE_IDS, EXPERIMENT)).willReturn(List.of(WRITE_GROUP));
    given(keycloak.groupMembers("rw")).willReturn(List.of(members));
  }

  private static DirectoryUser directoryUser(KeycloakUser user) {
    return DirectoryUser.from(user);
  }

  private Pis pisForReading(UUID experimentId) {
    return directory.pisForReading(List.of(experimentId)).get(experimentId);
  }
}
