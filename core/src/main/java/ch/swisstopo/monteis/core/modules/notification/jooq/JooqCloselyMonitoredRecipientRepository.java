package ch.swisstopo.monteis.core.modules.notification.jooq;

import static ch.swisstopo.monteis.core.jooq.generated.Tables.CLOSELY_MONITORED_RECIPIENT;

import ch.swisstopo.monteis.core.modules.notification.domain.CloselyMonitoredRecipientRepository;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class JooqCloselyMonitoredRecipientRepository
    implements CloselyMonitoredRecipientRepository {

  private final DSLContext dsl;

  public JooqCloselyMonitoredRecipientRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  @Override
  public Set<UUID> findRecipientIds() {
    return Set.copyOf(
        dsl.select(CLOSELY_MONITORED_RECIPIENT.USER_ID)
            .from(CLOSELY_MONITORED_RECIPIENT)
            .fetch(CLOSELY_MONITORED_RECIPIENT.USER_ID));
  }

  @Override
  @Transactional
  public void replaceRecipients(Set<UUID> userIds, Set<UUID> candidateIds) {
    RecipientListLock.lockUntilCommit(dsl, CLOSELY_MONITORED_RECIPIENT.getName());
    // lost the role => no candidate, kept so they count again once the role is back
    dsl.deleteFrom(CLOSELY_MONITORED_RECIPIENT)
        .where(CLOSELY_MONITORED_RECIPIENT.USER_ID.in(candidateIds))
        .and(CLOSELY_MONITORED_RECIPIENT.USER_ID.notIn(userIds))
        .execute();
    if (!userIds.isEmpty()) {
      dsl.insertInto(CLOSELY_MONITORED_RECIPIENT, CLOSELY_MONITORED_RECIPIENT.USER_ID)
          .valuesOfRows(userIds.stream().map(DSL::row).toList())
          .onConflictDoNothing()
          .execute();
    }
  }
}
