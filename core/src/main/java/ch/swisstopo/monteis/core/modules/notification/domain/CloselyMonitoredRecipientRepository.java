package ch.swisstopo.monteis.core.modules.notification.domain;

import java.util.Set;
import java.util.UUID;

public interface CloselyMonitoredRecipientRepository {

  Set<UUID> findRecipientIds();

  void replaceRecipients(Set<UUID> userIds, Set<UUID> candidateIds);
}
