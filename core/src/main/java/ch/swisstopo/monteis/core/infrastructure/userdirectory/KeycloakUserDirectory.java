package ch.swisstopo.monteis.core.infrastructure.userdirectory;

import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakAccessDeniedException;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakClient;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakGroup;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakUnavailableException;
import ch.swisstopo.monteis.core.infrastructure.keycloak.KeycloakUser;
import ch.swisstopo.monteis.core.infrastructure.security.CurrentUserProvider;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.Pis.AccessDenied;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.Pis.KeycloakUnavailable;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.Pis.Known;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class KeycloakUserDirectory implements UserDirectory {

  static final String READ_EXPERIMENT_IDS = "read_experiment_ids";
  static final String WRITE_EXPERIMENT_IDS = "write_experiment_ids";
  // not the role-users endpoint: misses users who get the admin role through the group
  static final String MONTEIS_ADMIN_GROUP = "/Monteis Admin";

  private static final String NO_REQUESTING_USER = "no requesting user to ask Keycloak with";
  private static final Logger log = LoggerFactory.getLogger(KeycloakUserDirectory.class);

  private record CacheKey(UUID requestingUserId, UUID experimentId) {}

  private record GroupsKey(CacheKey experiment, String attributeName) {}

  private final KeycloakClient keycloak;
  private final CurrentUserProvider currentUser;
  private final Cache<GroupsKey, List<DirectoryUser>> cache;
  private final Cache<UUID, List<DirectoryUser>> monteisAdminsByRequestingUser;

  KeycloakUserDirectory(
      KeycloakClient keycloak,
      CurrentUserProvider currentUser,
      UserDirectoryProperties properties) {
    this.keycloak = keycloak;
    this.currentUser = currentUser;
    this.cache =
        Caffeine.newBuilder()
            .expireAfterWrite(properties.cacheTtl())
            .maximumSize(properties.cacheMaxSize())
            .build();
    this.monteisAdminsByRequestingUser =
        Caffeine.newBuilder()
            .expireAfterWrite(properties.cacheTtl())
            .maximumSize(properties.cacheMaxSize())
            .build();
  }

  @Override
  public Map<UUID, Pis> pisForReading(Collection<UUID> experimentIds) {
    Optional<UUID> requestingUserId = currentUser.currentSubject();
    if (requestingUserId.isEmpty()) {
      return eachWith(experimentIds, noRequestingUser());
    }
    List<CacheKey> keys =
        experimentIds.stream().map(id -> new CacheKey(requestingUserId.get(), id)).toList();
    return loadPisUntilKeycloakFails(keys);
  }

  @Override
  public Pis pisForWriting(UUID experimentId) {
    Optional<CacheKey> key = keyForRequestingUser(experimentId);
    return key.map(this::fetchPis).orElseGet(KeycloakUserDirectory::noRequestingUser);
  }

  private Optional<CacheKey> keyForRequestingUser(UUID experimentId) {
    return currentUser.currentSubject().map(userId -> new CacheKey(userId, experimentId));
  }

  private static Pis noRequestingUser() {
    return new KeycloakUnavailable(NO_REQUESTING_USER);
  }

  private static Map<UUID, Pis> eachWith(Collection<UUID> experimentIds, Pis pis) {
    Map<UUID, Pis> pisByExperiment = new LinkedHashMap<>();
    experimentIds.forEach(id -> pisByExperiment.put(id, pis));
    return pisByExperiment;
  }

  private Map<UUID, Pis> loadPisUntilKeycloakFails(List<CacheKey> keys) {
    Map<UUID, Pis> pisByExperiment = new LinkedHashMap<>();
    KeycloakUnavailable outage = null;
    for (CacheKey key : keys) {
      List<DirectoryUser> cached = cache.getIfPresent(new GroupsKey(key, WRITE_EXPERIMENT_IDS));
      Pis pis;
      if (cached != null) {
        pis = new Known(cached);
      } else {
        pis = outage != null ? outage : fetchPis(key);
      }
      if (pis instanceof KeycloakUnavailable unavailable) {
        outage = unavailable;
      }
      pisByExperiment.put(key.experimentId(), pis);
    }
    return pisByExperiment;
  }

  private Pis fetchPis(CacheKey key) {
    try {
      List<DirectoryUser> pis =
          enabledMembersOf(findGroupsWith(WRITE_EXPERIMENT_IDS, key.experimentId()));
      cache.put(new GroupsKey(key, WRITE_EXPERIMENT_IDS), pis);
      return new Known(pis);
    } catch (UserDirectoryDeniedException e) {
      return new AccessDenied(e.getMessage());
    } catch (UserDirectoryUnavailableException e) {
      log.warn("Keycloak is unavailable, not asking it again in this call: {}", e.getMessage());
      return new KeycloakUnavailable(e.getMessage());
    }
  }

  @Override
  public ExperimentMembers findMembersOf(UUID experimentId) {
    CacheKey key =
        keyForRequestingUser(experimentId)
            .orElseThrow(() -> new UserDirectoryUnavailableException(NO_REQUESTING_USER));
    List<DirectoryUser> pis = findMembersOfGroupsWith(WRITE_EXPERIMENT_IDS, key);
    List<DirectoryUser> readers = findMembersOfGroupsWith(READ_EXPERIMENT_IDS, key);
    return new ExperimentMembers(pis, usersOutside(readers, pis));
  }

  private List<DirectoryUser> findMembersOfGroupsWith(String attributeName, CacheKey key) {
    // loader throws on failure => caffeine caches answers only
    return cache.get(
        new GroupsKey(key, attributeName),
        k -> enabledMembersOf(findGroupsWith(attributeName, key.experimentId())));
  }

  @Override
  public List<DirectoryUser> findMonteisAdmins() {
    UUID requestingUserId =
        currentUser
            .currentSubject()
            .orElseThrow(() -> new UserDirectoryUnavailableException(NO_REQUESTING_USER));
    // loader throws on failure => caffeine caches answers only
    return monteisAdminsByRequestingUser.get(
        requestingUserId, k -> enabledMembersOf(List.of(findMonteisAdminGroup())));
  }

  private KeycloakGroup findMonteisAdminGroup() {
    // admin role comes from this group => missing group = realm error, not "no admins"
    return askKeycloak(() -> keycloak.findGroupByPath(MONTEIS_ADMIN_GROUP))
        .orElseThrow(() ->
            new UserDirectoryDeniedException(
                "Keycloak group "
                    + MONTEIS_ADMIN_GROUP
                    + " not found, the realm is misconfigured"));
  }

  private static List<DirectoryUser> usersOutside(
      List<DirectoryUser> users, List<DirectoryUser> excluded) {
    return users.stream().filter(user -> !excluded.contains(user)).toList();
  }

  private List<KeycloakGroup> findGroupsWith(String attributeName, UUID experimentId) {
    return askKeycloak(
        () -> keycloak.findGroupsByAttribute(attributeName, experimentId.toString()));
  }

  private List<DirectoryUser> enabledMembersOf(List<KeycloakGroup> groups) {
    return distinctSortedByName(
        groups.stream()
            .flatMap(group -> askKeycloak(() -> keycloak.groupMembers(group.id())).stream())
            .filter(KeycloakUser::enabled)
            .map(DirectoryUser::from));
  }

  private static <T> T askKeycloak(Supplier<T> request) {
    try {
      return request.get();
    } catch (KeycloakAccessDeniedException e) {
      throw new UserDirectoryDeniedException(e.getMessage());
    } catch (KeycloakUnavailableException e) {
      throw new UserDirectoryUnavailableException(e.getMessage());
    }
  }

  private static List<DirectoryUser> distinctSortedByName(Stream<DirectoryUser> users) {
    return users.distinct().sorted(DirectoryUser.BY_NAME).toList();
  }
}
