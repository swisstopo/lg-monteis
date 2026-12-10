package ch.swisstopo.monteis.core.modules.notification.domain;

import ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUser;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public record RecipientCandidate(DirectoryUser user, boolean selected) {

  public static List<RecipientCandidate> selecting(
      List<DirectoryUser> candidates, Collection<UUID> selectedIds) {
    return candidates.stream()
        .map(user -> new RecipientCandidate(user, selectedIds.contains(user.id())))
        .toList();
  }
}
