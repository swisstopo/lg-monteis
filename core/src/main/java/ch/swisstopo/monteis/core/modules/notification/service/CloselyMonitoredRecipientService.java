package ch.swisstopo.monteis.core.modules.notification.service;

import static ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUsers.idsOutside;
import static ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUsers.rejectUsersOutside;

import ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUser;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.UserDirectory;
import ch.swisstopo.monteis.core.modules.notification.domain.CloselyMonitoredRecipientRepository;
import ch.swisstopo.monteis.core.modules.notification.domain.RecipientCandidate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class CloselyMonitoredRecipientService {

  public static final String RECIPIENT_NOT_ELIGIBLE_KEY =
      "notification.closelyMonitored.recipients.not-eligible";

  private static final String USER_IDS_FIELD = "userIds";

  private final CloselyMonitoredRecipientRepository recipientRepository;
  private final UserDirectory userDirectory;

  public CloselyMonitoredRecipientService(
      CloselyMonitoredRecipientRepository recipientRepository, UserDirectory userDirectory) {
    this.recipientRepository = recipientRepository;
    this.userDirectory = userDirectory;
  }

  public List<RecipientCandidate> recipients() {
    List<DirectoryUser> monteisAdmins = userDirectory.findMonteisAdmins();
    return candidatesSelecting(monteisAdmins, recipientRepository.findRecipientIds());
  }

  public List<RecipientCandidate> replace(Set<UUID> userIds) {
    // asked before the write: keycloak down => 503 with nothing stored
    List<DirectoryUser> monteisAdmins = userDirectory.findMonteisAdmins();
    rejectUsersOutside(userIds, monteisAdmins, USER_IDS_FIELD, RECIPIENT_NOT_ELIGIBLE_KEY);
    // lost the role => hidden from the list, kept so they count again once the role is back
    Set<UUID> hiddenIds = idsOutside(recipientRepository.findRecipientIds(), monteisAdmins);
    recipientRepository.replaceRecipients(union(userIds, hiddenIds));
    return candidatesSelecting(monteisAdmins, userIds);
  }

  private static List<RecipientCandidate> candidatesSelecting(
      List<DirectoryUser> candidates, Collection<UUID> selectedIds) {
    return candidates.stream()
        .map(user -> new RecipientCandidate(user, selectedIds.contains(user.id())))
        .toList();
  }

  private static Set<UUID> union(Set<UUID> first, Set<UUID> second) {
    return Stream.concat(first.stream(), second.stream()).collect(Collectors.toUnmodifiableSet());
  }
}
