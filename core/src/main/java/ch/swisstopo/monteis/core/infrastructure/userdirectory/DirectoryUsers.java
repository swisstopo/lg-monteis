package ch.swisstopo.monteis.core.infrastructure.userdirectory;

import ch.swisstopo.monteis.core.infrastructure.exception.FieldBusinessValidationException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class DirectoryUsers {

  private DirectoryUsers() {}

  public static void rejectUsersOutside(
      Set<UUID> ids, List<DirectoryUser> allowed, String field, String messageKey) {
    Set<UUID> outside = idsOutside(ids, allowed);
    if (!outside.isEmpty()) {
      throw new FieldBusinessValidationException(field, outside, messageKey, Map.of());
    }
  }

  public static Set<UUID> idsOf(List<DirectoryUser> users) {
    return users.stream().map(DirectoryUser::id).collect(Collectors.toUnmodifiableSet());
  }

  private static Set<UUID> idsOutside(Collection<UUID> ids, List<DirectoryUser> users) {
    Set<UUID> userIds = idsOf(users);
    return ids.stream().filter(id -> !userIds.contains(id)).collect(Collectors.toUnmodifiableSet());
  }
}
