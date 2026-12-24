package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.notification.api.MailAddressMask;
import com.freesia.system.notification.api.MailResult.Acceptance;
import com.freesia.system.notification.api.MailResult.Result;
import com.freesia.system.notification.internal.account.dto.SenderAccount;
import com.freesia.system.notification.internal.delivery.mapper.MailHealthWrites;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.management.service.MailManagement;
import com.freesia.system.notification.internal.record.mapper.DeliveryWrites;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Transaction boundaries for the non-replayable facts. Never executes the transport inside one. */
@Component
final class DeliveryLedger {
    private final AuditAuthority authority;
    private final MailManagement management;
    private final DeliveryWrites writes;
    private final MailHealthWrites health;
    private final JdbcClient jdbc;
    private final MailExecutionOwner owner;
    private final RecordExitedMailOwner exits;

    DeliveryLedger(MailManagement management, DeliveryWrites writes, MailHealthWrites health, JdbcClient jdbc,
                   MailExecutionOwner owner, RecordExitedMailOwner exits, AuditAuthority authority) {
        this.authority = authority;
        this.management = management; this.writes = writes; this.health = health; this.jdbc = jdbc;
        this.owner = owner; this.exits = exits;
    }

    UUID open(String purpose, String language, List<MailTransport.Target> targets, UUID actor, boolean test) {
        List<DeliveryWrites.Mask> masks = targets.stream()
                .map(t -> new DeliveryWrites.Mask(t.code(), t.role(), MailAddressMask.format(t.address())))
                .toList();
        Supplier<UUID> open = () -> {
            // The sender API also accepts jobs outside an HTTP request. Persist the source before queuing.
            var creator = actor == null ? Creator.SYSTEM : Creator.current();
            if (actor != null && !actor.equals(creator.id())) creator = Creator.from(authority.snapshot(actor));
            UUID id = writes.open(purpose, language, owner.id(), creator);
            require(writes.targets(id, masks, creator) == masks.size());
            return id;
        };
        return test ? management.read(actor, "system:mail-account:test", open) : management.transaction(open);
    }

    void admit(UUID id, boolean async) {
        exits.observe(); // at most one bounded page; never on record queries or in a transport transaction
        management.transaction(() -> { require(writes.admit(id, async ? "QUEUED" : "NOT_ATTEMPTED") == 1); return null; });
    }

    record Attempt(UUID message, UUID id, UUID account, long version, long epoch, UUID trial, String owner, boolean test) {}

    /** Called inside the same transaction that locks the config and claims any exclusive trial. */
    Attempt prepare(UUID message, SenderAccount config, long epoch, UUID trial, String owner, boolean test, int targets) {
        UUID attempt = writes.prepare(message, config.id(), config.name(), config.configVersion(), epoch, trial, owner);
        require(writes.prepareTargets(message, attempt) == targets);
        require(writes.uncertainTargets(message) == targets);
        require(writes.uncertain(message) == 1);
        return new Attempt(message, attempt, config.id(), config.configVersion(), epoch, trial, owner, test);
    }

    record Saved(boolean confirmed, boolean firstWriteClean) {}

    Saved finish(Attempt a, MailTransport.Report report, Instant started, Instant finished, int count) {
        Result result = Result.valueOf(report.outcome().name());
        var targets = report.targets().entrySet().stream().map(e -> new DeliveryWrites.Fact(e.getKey(), e.getValue().name())).toList();
        Instant end = report.executionEnded() ? finished : null;
        return persist(() -> {
            if (writes.finish(a.id, a.owner, result.name(), report.reason().name(), started, end) == 0) {
                return confirms(a, result.name(), report.reason().name());
            }
            require(writes.finishTargets(a.message, a.id, targets) == targets.size());
            require(writes.copyTargets(a.message, a.id) == targets.size());
            require(writes.summarize(a.message, "ACCEPTED", result.name(), count, end) == 1);
            updateHealth(a, report);
            return true;
        }, () -> confirms(a, result.name(), report.reason().name()));
    }

    /** In-process evidence that this gate was never crossed; never a timeout, lease, or startup sweep. */
    Saved neverStarted(Attempt a, List<MailTransport.Target> targets, UUID previousAttempt, Result previous, int count,
                       Result stopped) {
        var facts = targets.stream().map(t -> new DeliveryWrites.Fact(t.code(), "NOT_ATTEMPTED")).toList();
        Instant end = Instant.now();
        Result summary = previous == null ? stopped : previous;
        return persist(() -> {
            // A RETURNING id is visible in the callback before COMMIT, even when that commit later rolls
            // back. Lock the logical row first: this also waits out a still-resolving gate transaction.
            lockMessage(a.message);
            int changed = writes.finish(a.id, a.owner, stopped.name(), "NOT_STARTED", null, end);
            if (changed == 0) {
                if (!absent(a)) return confirms(a, stopped.name(), "NOT_STARTED");
                // The failed prepare + target/health changes never committed. Do not create a fictitious
                // attempt, release a nonexistent trial, or overwrite the previous reliable target facts.
                return writes.finishWithoutNewAttempt(a.message, previousAttempt, "ACCEPTED", summary.name(), count, end) == 1;
            }
            require(writes.finishTargets(a.message, a.id, facts) == facts.size());
            require(writes.copyTargets(a.message, previousAttempt == null ? a.id : previousAttempt) == facts.size());
            require(writes.summarize(a.message, "ACCEPTED", summary.name(), count, end) == 1);
            if (a.trial != null) health.endTrial(a.account, a.version, a.epoch, a.trial, a.owner, "RELEASE");
            return true;
        }, () -> {
            lockMessage(a.message);
            return confirms(a, stopped.name(), "NOT_STARTED") || (absent(a)
                    && confirmsSummary(a.message, Acceptance.ACCEPTED, summary, count));
        });
    }

    private void lockMessage(UUID id) {
        jdbc.sql("SELECT id FROM freesia.mail_message WHERE id=:id FOR UPDATE").param("id", id).query(UUID.class).single();
    }
    private boolean absent(Attempt a) {
        return jdbc.sql("SELECT NOT EXISTS(SELECT 1 FROM freesia.mail_attempt WHERE id=:id)")
                .param("id", a.id).query(Boolean.class).single();
    }

    Saved noAttempt(UUID id, Acceptance admission, Result result) {
        Instant end = Instant.now();
        return persist(() -> {
            lockMessage(id);
            return writes.finishWithoutNewAttempt(id, null, admission.name(), result.name(), 0, end) == 1;
        }, () -> confirmsSummary(id, admission, result, 0));
    }

    private boolean confirmsSummary(UUID id, Acceptance admission, Result result, int count) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM freesia.mail_message WHERE id=:id AND acceptance=:acceptance
                     AND result=:result AND record_confirmed AND attempt_count=:count AND finished_at IS NOT NULL
                     AND (:count>0 OR NOT EXISTS(SELECT 1 FROM freesia.mail_attempt WHERE message_id=:id)))
                """).param("id", id).param("acceptance", admission.name()).param("result", result.name())
                .param("count", count).query(Boolean.class).single();
    }

    private void updateHealth(Attempt a, MailTransport.Report report) {
        if (a.test || !report.executionEnded()) return;
        // Serialize with config writes too, not just other health updates. A SELECT snapshot in UPDATE ... FROM
        // alone could still refer to the old account generation while a concurrent edit commits.
        jdbc.sql("SELECT config_version FROM freesia.mail_account WHERE id=:id FOR SHARE")
                .param("id", a.account).query(Long.class).single();
        boolean accepted = report.outcome() == MailTransport.Outcome.SMTP_ACCEPTED;
        boolean rejected = report.outcome() == MailTransport.Outcome.NOT_ACCEPTED_TEMPORARY
                || report.outcome() == MailTransport.Outcome.NOT_ACCEPTED_PERMANENT;
        boolean addressOnly = rejected && (report.reason() == MailTransport.Reason.ADDRESS_TEMPORARY
                || report.reason() == MailTransport.Reason.ADDRESS_PERMANENT);
        boolean accountFault = rejected && (report.reason() == MailTransport.Reason.ACCOUNT_TEMPORARY
                || report.reason() == MailTransport.Reason.ACCOUNT_PERMANENT);
        if (a.trial != null) {
            health.endTrial(a.account, a.version, a.epoch, a.trial, a.owner, accepted ? "HEAL" : addressOnly ? "RELEASE" : "AVOID");
        } else if (accepted || accountFault) {
            health.normal(a.account, a.version, a.epoch, accepted);
        }
    }

    private boolean confirms(Attempt a, String result, String reason) {
        // Finish, all target facts, the summary and the health change commit atomically.
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM freesia.mail_attempt WHERE id=:id AND message_id=:message
                              AND execution_owner=:owner AND result=:result AND safe_reason=:reason)
                """).param("id", a.id).param("message", a.message).param("owner", a.owner)
                .param("result", result).param("reason", reason).query(Boolean.class).single();
    }

    private Saved persist(BooleanSupplier write, BooleanSupplier readBack) {
        for (int n = 0; n < 3; n++) {
            try {
                if (management.transaction(write::getAsBoolean)) return new Saved(true, n == 0);
            } catch (RuntimeException uncertain) { /* No protocol call from this compensation loop. */ }
            try {
                if (management.transaction(readBack::getAsBoolean)) return new Saved(true, false);
            } catch (RuntimeException unavailable) { /* Retry this same keyed fact, not the delivery. */ }
        }
        return new Saved(false, false);
    }

    private static void require(boolean recorded) {
        if (!recorded) throw new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED);
    }
}
