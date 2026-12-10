package ch.swisstopo.monteis.core.modules.notification.jooq;

import org.jooq.DSLContext;

final class RecipientListLock {

  private RecipientListLock() {}

  // concurrent saves miss each other's inserts => merged list
  // advisory: no rls update policy => select for update locks no rows
  static void lockUntilCommit(DSLContext dsl, String listKey) {
    dsl.fetch("select 1 from pg_advisory_xact_lock(hashtextextended(?, 0))", listKey);
  }
}
