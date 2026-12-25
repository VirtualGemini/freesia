package com.freesia.system.iam.internal.authorization.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationTransactions;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.iam.internal.authorization.query.PermissionQueries;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import com.freesia.framework.security.GlobalResourceAccess;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** One transaction orders IAM management changes with permission revocation and successful audit. */
@Component
public class ManagementActions {
    private final AuditAuthority authority;
    private final RuntimeLogMessages logs;
    private final GlobalResourceAccess access;
    private final PermissionQueries permissions;
    private final OperationAudits operations;
    private final TransactionTemplate transaction;
    private final OperationTransactions commands;

    public ManagementActions(GlobalResourceAccess access, PermissionQueries permissions, OperationAudits operations,
                             PlatformTransactionManager transactions, AuditAuthority authority, RuntimeLogMessages logs,
                             OperationTransactions commands) {
        this.commands = commands;
        this.authority = authority;
        this.logs = logs;
        this.access = access; this.permissions = permissions; this.operations = operations;
        transaction = new TransactionTemplate(transactions);
    }

    public Creator creator(UUID actor) { return Creator.forActor(authority, actor); }

    /** Only wrap the single row write with the unique field, not its role bindings or audit. */
    public static int uniqueField(IamErrorCode conflict, java.util.function.IntSupplier write) {
        try { return write.getAsInt(); }
        catch (DuplicateKeyException duplicate) { throw new ApiException(conflict); }
    }

    public <T> T run(UUID actor, String permission, String type, String target, String trace, Supplier<T> work) {
        return runBatch(actor, permission, type, Collections.singletonList(target), trace, work);
    }

    /** Consistent sensitive preview, serialized with the same authoritative management writes. */
    public <T> T inspect(UUID actor, String permission, Supplier<T> work) {
        return transaction.execute(status -> {
            lockAndAuthorize(actor, permission);
            return work.get();
        });
    }

    public <T> T runBatch(UUID actor, String permission, String type, List<String> targets, String trace, Supplier<T> work) {
        var audit = audit(actor, permission, type, trace);
        return commands.execute(transaction, permission, command -> {
            lockAndAuthorize(actor, permission);
            T result = work.get();
            // The first receipt proves the entire atomic batch. Every target has its own fact.
            for (int i = 0; i < targets.size(); i++) {
                String target = targets.get(i);
                audit.succeeded(target == null && result instanceof UUID ? result.toString() : target,
                        i == 0 ? command : UUID.randomUUID());
            }
            return result;
        }, failure -> {
            RuntimeException error = failure instanceof DataIntegrityViolationException
                    ? new ApiException(IamErrorCode.DUPLICATE_RESOURCE) : failure;
            for (String target : targets) audit.failed(target, error);
            return error;
        });
    }

    /** Carry the same attribution through success in the caller's transaction and failure after rollback. */
    public Audit audit(UUID actor, String permission, String type, String trace) {
        return new Audit(actor, permission, type, trace);
    }

    public final class Audit {
        private final UUID actor;
        private final String permission;
        private final String type;
        private final String trace;

        private Audit(UUID actor, String permission, String type, String trace) {
            this.actor = actor;
            this.permission = permission;
            this.type = type;
            this.trace = trace;
        }

        public void succeeded(String target) {
            succeeded(target, null);
        }

        private void succeeded(String target, UUID receipt) {
            operations.inTransaction(new OperationAudit(actor, permission, type, target, true, "OK", trace, Instant.now(), receipt, null));
        }

        public void failed(String target, RuntimeException error) {
            try {
                String code = OperationAudit.failure(error);
                operations.failureIndependently(new OperationAudit(actor, permission, type, target, false, code, trace, Instant.now()));
            } catch (RuntimeException unavailable) {
                LoggerFactory.getLogger(ManagementActions.class).error(logs.resolve("iam.message.log.management-audit-failed", permission));
            }
        }
    }

    private void lockAndAuthorize(UUID actor, String permission) {
        access.lockGrantChanges();
        if (!permissions.permissionsOf(actor).contains(permission)) throw new ApiException(CommonErrorCode.FORBIDDEN);
    }
}
