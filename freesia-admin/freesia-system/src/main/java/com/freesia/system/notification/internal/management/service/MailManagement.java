package com.freesia.system.notification.internal.management.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.data.TransactionLock;
import com.freesia.framework.security.AuthenticatedSessionSource;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Runs local configuration operations, never SMTP, inside the authoritative access boundary. */
@Component
public final class MailManagement {
    private static final TransactionLock CONFIGURATION = new TransactionLock(2);
    private final JdbcClient jdbc;
    private final AuditAuthority authority;
    private final RuntimeLogMessages logs;
    private final AuthenticatedSessionSource sessions;
    private final GlobalResourceAccess access;
    private final OperationAudits operations;
    private final TransactionTemplate tx;
    private final TransactionTemplate configuration;
    private final OperationReceipts receipts;

    public MailManagement(AuthenticatedSessionSource sessions, GlobalResourceAccess access,
                          OperationAudits operations, OperationReceipts receipts, PlatformTransactionManager transactions,
                          AuditAuthority authority, RuntimeLogMessages logs, JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.authority = authority;
        this.logs = logs;
        this.sessions = sessions;
        this.access = access;
        this.operations = operations;
        this.tx = new TransactionTemplate(transactions);
        this.receipts = receipts;
        this.configuration = new TransactionTemplate(transactions);
        configuration.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Creator creator(UUID actor) { return Creator.forActor(authority, actor); }

    public UUID actor(String token) { return sessions.authenticate(token, false); }
    public void require(UUID actor, String permission) { access.requirePermission(actor, permission); }

    public <T> T transaction(Supplier<T> work) {
        try { return tx.execute(status -> work.get()); }
        catch (DuplicateKeyException duplicate) { throw new ApiException(MailErrorCode.DUPLICATE_RESOURCE); }
        catch (DataAccessException | TransactionException failure) {
            // Driver exceptions can include bound credentials, template text or addresses.
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** Take both locks before selecting candidates or touching health rows, never across SMTP. */
    public <T> T withStableConfiguration(Supplier<T> work) {
        return transaction(() -> {
            access.stabilizeGrants();
            CONFIGURATION.shared(jdbc);
            return work.get();
        });
    }

    public <T> T read(UUID actor, String permission, Supplier<T> work) {
        return withStableConfiguration(() -> {
            require(actor, permission);
            return work.get();
        });
    }

    public <T> T readAny(UUID actor, java.util.List<String> permissions, Supplier<T> work) {
        return withStableConfiguration(() -> {
            for (String permission : permissions) {
                try { require(actor, permission); }
                catch (ApiException denial) {
                    if (denial.errorCode() == CommonErrorCode.FORBIDDEN) continue;
                    throw denial;
                }
                return work.get();
            }
            throw new ApiException(CommonErrorCode.FORBIDDEN);
        });
    }

    public <T> T write(UUID actor, String permission, String type, String target, String trace, Supplier<T> work) {
        UUID command = UUID.randomUUID();
        var completion = new AtomicInteger(TransactionSynchronization.STATUS_UNKNOWN);
        var saved = new AtomicReference<T>();
        try {
            return configuration.execute(status -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int state) { completion.set(state); }
                });
                access.stabilizeGrants();
                CONFIGURATION.exclusive(jdbc);
                require(actor, permission);
                T result = work.get();
                String id = target == null && result instanceof UUID uuid ? uuid.toString() : target;
                operations.inTransaction(new OperationAudit(actor, permission, type, id, true, "OK", trace, Instant.now(), command, null));
                if (!receipts.confirms(command, permission, "OK")) {
                    throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
                }
                saved.set(result);
                return result;
            });
        } catch (RuntimeException failure) {
            if (completion.get() != TransactionSynchronization.STATUS_ROLLED_BACK) {
                // A lost commit acknowledgement is not failure. Recover only from a correlated fact,
                // never by replaying a command (in particular, a template enable or batch deletion).
                try { if (receipts.confirms(command, permission, "OK")) return saved.get(); }
                catch (RuntimeException unavailable) { /* no positive evidence */ }
                throw new ApiException(permission.endsWith(":delete") ? MailErrorCode.DELETE_UNCONFIRMED
                        : MailErrorCode.SAVE_UNCONFIRMED);
            }
            RuntimeException rejected = failure instanceof DuplicateKeyException ? new ApiException(switch (type) {
                case "MAIL_GROUP" -> MailErrorCode.GROUP_TAKEN;
                case "MAIL_ACCOUNT" -> MailErrorCode.ACCOUNT_TAKEN;
                default -> MailErrorCode.DUPLICATE_RESOURCE;
            }) :
                    failure instanceof DataAccessException || failure instanceof TransactionException ? new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE) : failure;
            try {
                String code = OperationAudit.failure(rejected);
                operations.failureIndependently(new OperationAudit(actor, permission, type, target, false, code, trace, Instant.now()));
            } catch (RuntimeException unavailable) {
                LoggerFactory.getLogger(MailManagement.class).warn(
                        logs.resolve("notification.message.log.audit-failed", permission));
            }
            throw rejected;
        }
    }
}
