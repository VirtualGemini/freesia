package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.error.ApiException;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.management.service.MailManagement;
import com.freesia.system.notification.internal.record.mapper.ExitedOwnerWrites;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/** Bounded evidence reconciliation, NOT a recovery queue. No payloads, transport, source or audit writer. */
@Component
final class RecordExitedMailOwner {
    private final MailExecutionOwner current;
    private final MailManagement management;
    private final GlobalResourceAccess access;
    private final JdbcClient jdbc;
    private final ExitedOwnerWrites writes;
    private final ReentrantLock scanning = new ReentrantLock();
    private String afterOwner;
    RecordExitedMailOwner(MailExecutionOwner current, MailManagement management, GlobalResourceAccess access,
                          JdbcClient jdbc, ExitedOwnerWrites writes) {
        this.current = current; this.management = management; this.access = access; this.jdbc = jdbc; this.writes = writes;
    }
    private record Candidate(UUID id, String owner) {}

    @EventListener(ApplicationReadyEvent.class)
    void observe() {
        if (current.namespace() == null || !scanning.tryLock()) return;
        try {
            // Select only namespace-local owner identities before obtaining OS evidence. No other
            // incarnation's individual messages or health are inspected on the strength of a DB row.
            String keyset = afterOwner == null ? "" : " AND execution_owner COLLATE \"C\">:after";
            var owners = management.transaction(() -> {
                var query = jdbc.sql("""
                        SELECT DISTINCT execution_owner COLLATE "C" AS candidate FROM freesia.mail_message
                        WHERE acceptance='ACCEPTED' AND finished_at IS NULL AND execution_owner COLLATE "C" >= :low AND execution_owner COLLATE "C" < :high
                            AND execution_owner<>:self
                        """ + keyset + " ORDER BY candidate LIMIT 4").param("low", current.namespace()+":").param("high", current.namespace()+";")
                        .param("self", current.id());
                if (afterOwner != null) query = query.param("after", afterOwner);
                return query.query(String.class).list();
            });
            for (String owner : owners) {
                afterOwner = owner;
                if (!current.ended(owner)) continue;
                var messages = management.transaction(() -> jdbc.sql("""
                        SELECT id FROM freesia.mail_message WHERE execution_owner COLLATE "C"=:owner AND acceptance='ACCEPTED'
                            AND finished_at IS NULL ORDER BY id LIMIT 16
                        """).param("owner", owner).query(UUID.class).list());
                for (UUID id : messages) management.transaction(() -> { reconcile(new Candidate(id, owner)); return null; });
            }
            if (owners.size()<4) afterOwner = null;
        } catch (RuntimeException unavailable) {
            // A database/FS outage, missing old schema, or losing a commit receipt is never evidence of exit.
            // Leave rows unchanged or accept the already committed end fact. Never resume their work.
        } finally { scanning.unlock(); }
    }

    private void reconcile(Candidate row) {
        access.stabilizeGrants(); // the same ordering as config/health changes; no external I/O inside
        boolean unfinished = !jdbc.sql("""
                SELECT id FROM freesia.mail_message WHERE id=:id AND execution_owner=:owner
                    AND acceptance='ACCEPTED' AND finished_at IS NULL FOR UPDATE SKIP LOCKED
                """).param("id", row.id).param("owner", row.owner).query(UUID.class).list().isEmpty();
        if (!unfinished || writes.neverPrepared(row.id, row.owner) == 1) return;
        // The JVM is gone, but PostgreSQL can still be resolving a result transaction. Do not
        // contend with that writer or fall back to an earlier attempt when its newest row is busy.
        var last = jdbc.sql("""
                SELECT id FROM freesia.mail_attempt WHERE id=(SELECT id FROM freesia.mail_attempt
                    WHERE message_id=:id ORDER BY id DESC LIMIT 1) AND execution_owner=:owner
                    AND finished_at IS NULL FOR UPDATE SKIP LOCKED
                """).param("id", row.id).param("owner", row.owner).query(UUID.class).optional();
        if (last.isEmpty()) return;
        UUID attempt = last.get();
        if (writes.endAttempt(row.id, attempt, row.owner) != 1) return;
        if (writes.endMessage(row.id, attempt, row.owner) != 1)
            throw new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED);
        writes.endOriginalTrial(row.id, attempt, row.owner);
    }
}
