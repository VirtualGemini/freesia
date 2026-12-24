package com.freesia.system.file.internal.management.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.AuthenticatedSessionSource;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.file.internal.management.dto.FileError;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Short authoritative sections only. Object I/O runs outside these transactions. */
@Component
public final class FileActions {
    private final FileLocks files;
    private final AuditAuthority authority;
    private final RuntimeLogMessages logs;
    private final AuthenticatedSessionSource sessions;
    private final GlobalResourceAccess access;
    private final TransactionTemplate tx;
    private final OperationAudits operations;
    private final OperationReceipts receipts;

    public FileActions(AuthenticatedSessionSource sessions, GlobalResourceAccess access, PlatformTransactionManager manager,
                       OperationAudits operations, OperationReceipts receipts, AuditAuthority authority,
                       RuntimeLogMessages logs, FileLocks files) {
        this.files = files;
        this.authority = authority;
        this.logs = logs;
        this.sessions = sessions; this.access = access; this.tx = new TransactionTemplate(manager);
        this.operations = operations; this.receipts = receipts;
    }

    public Creator creator(UUID actor) { return Creator.forActor(authority, actor); }

    public UUID actor(String token) { return sessions.authenticate(token, false); }
    public void shared(UUID actor, String permission) { access.requirePermission(actor, permission); }

    public <T> T inspect(Supplier<T> work) {
        return tx.execute(status -> {
            access.stabilizeGrants();
            files.stabilize();
            return work.get();
        });
    }

    public <T> T change(UUID actor, String permission, UUID target, Supplier<T> work) {
        return changeBatch(actor, permission, Collections.singletonList(target), work);
    }

    public <T> T changeBatch(UUID actor, String permission, List<UUID> targets, Supplier<T> work) {
        return transact(actor, permission, targets, work, ignored -> true);
    }

    /** A competing request may already have committed the result. A replay is a read, not a second change. */
    public <T> T changeOnce(UUID actor, String permission, UUID target, Supplier<T> work, Predicate<T> changed) {
        return transact(actor, permission, List.of(target), work, changed);
    }

    private <T> T transact(UUID actor, String permission, List<UUID> targets, Supplier<T> work, Predicate<T> changed) {
        if (targets.isEmpty()) throw FileError.INVALID.error();
        var outcome = new Outcome<T>();
        UUID correlation = UUID.randomUUID();
        try {
            return tx.execute(status -> {
                TransactionSynchronizationManager.registerSynchronization(outcome);
                access.stabilizeGrants();
                files.change();
                outcome.value = work.get();
                if (!changed.test(outcome.value)) return outcome.value;
                // Distinct receipts per target; the first proves the outcome of the whole transaction.
                for (int i = 0; i < targets.size(); i++) {
                    UUID target = targets.get(i);
                    UUID id = target == null && outcome.value instanceof UUID generated ? generated : target;
                    UUID receipt = i == 0 ? correlation : UUID.randomUUID();
                    operations.inTransaction(event(actor, permission, id, "OK", receipt));
                    if (!receipts.confirms(receipt, permission, "OK")) {
                        throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
                    }
                }
                return outcome.value;
            });
        } catch (RuntimeException failure) {
            if (outcome.state != TransactionSynchronization.STATUS_ROLLED_BACK) {
                // Never compensate a possibly committed upload or replay a write on a lost acknowledgement.
                try { if (receipts.confirms(correlation, permission, "OK")) return outcome.value; }
                catch (RuntimeException unavailable) { /* no positive evidence */ }
                throw FileError.UNCERTAIN.error();
            }
            var rejected = failure instanceof DataAccessException || failure instanceof TransactionException
                    ? new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE) : failure;
            for (UUID target : targets) failed(actor, permission, target, rejected);
            throw rejected;
        }
    }

    public void logBatchFailure(UUID id, ApiException failure) {
        LoggerFactory.getLogger(FileActions.class).warn(
                logs.resolve("file.message.log.batch-failed", id, failure.errorCode().i18nKey()));
    }

    public void failed(UUID actor, String permission, UUID target, RuntimeException failure) {
        String code = OperationAudit.failure(failure);
        if (failure instanceof ApiException api && api.errorCode() instanceof FileError error && error.httpStatus() >= 500) {
            LoggerFactory.getLogger(FileActions.class).warn(logs.resolve("file.message.log.operation-failed",
                    permission, error.code(), error.name()));
        }
        try { operations.failureIndependently(event(actor, permission, target, code, null)); }
        catch (RuntimeException unavailable) {
            LoggerFactory.getLogger(FileActions.class).warn(logs.resolve("file.message.log.audit-failed", permission));
        }
    }

    private OperationAudit event(UUID actor, String action, UUID target, String code, UUID correlation) {
        String type = switch (action) {
            case "file:object:cleanup", "file:reconcile:cleanup", "file:direct:apply",
                    "file:direct:complete", "file:direct:cleanup" -> "FILE_OBJECT";
            default -> action.startsWith("system:file-config:") ? "FILE_CONFIG" : "FILE";
        };
        return new OperationAudit(actor, action, type, target == null ? null : target.toString(), correlation != null,
                code, MDC.get("traceId"), Instant.now(), correlation, null);
    }

    private static final class Outcome<T> implements TransactionSynchronization {
        private int state = STATUS_UNKNOWN;
        private T value;
        @Override public void afterCompletion(int status) { state = status; }
    }
}
