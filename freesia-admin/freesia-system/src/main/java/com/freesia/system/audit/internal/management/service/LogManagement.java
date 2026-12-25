package com.freesia.system.audit.internal.management.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.AuthenticatedSessionSource;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationTransactions;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogOptions;
import com.freesia.system.audit.internal.management.dto.LogPage;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import com.freesia.system.audit.internal.management.query.LogQueries;
import com.freesia.system.audit.internal.operation.dto.OperationObservation;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

@Component
public final class LogManagement {
    private final AuthenticatedSessionSource sessions;
    private final AuditAuthority authority;
    private final GlobalResourceAccess grants;
    private final LogQueries queries;
    private final TransactionTemplate tx;
    private final OperationAudits operations;
    private final OperationTransactions commands;
    private final RuntimeLogMessages messages;

    public LogManagement(AuthenticatedSessionSource sessions, AuditAuthority authority, GlobalResourceAccess grants,
                         LogQueries queries, PlatformTransactionManager manager, OperationAudits operations,
                         OperationTransactions commands, RuntimeLogMessages messages) {
        this.sessions = sessions;
        this.authority = authority;
        this.grants = grants;
        this.queries = queries;
        this.tx = new TransactionTemplate(manager);
        this.operations = operations;
        this.commands = commands;
        this.messages = messages;
    }

    public LogPage list(String token, LogKind kind, Map<String, String> params) {
        boolean search = "true".equals(params.get("__operationLogQuery")) || params.keySet().stream()
                .anyMatch(key -> !Set.of("current", "size", "cursor", "__operationLogQuery").contains(key));
        return execute(token, kind, search ? "QUERY" : null, scope -> queries.list(kind, scope, params));
    }

    public LogOptions options(String token, LogKind kind) {
        return execute(token, kind, null, scope -> queries.options(kind, scope));
    }

    public List<Integer> statuses(String token) {
        return execute(token, LogKind.API, null, queries::statuses);
    }

    public LogRecord.Detail detail(String token, LogKind kind, UUID id) {
        return execute(token, kind, id.toString(), scope -> queries.detail(kind, scope, id));
    }

    public List<OperationObservation> observations(String token, UUID target) {
        return execute(token, LogKind.OPERATION, "QUERY", scope -> queries.observations(scope, target));
    }

    private <T> T execute(String token, LogKind kind, String target,
                          Function<com.freesia.framework.security.DataRange, T> work) {
        String permission = kind.permission("query");
        UUID actor = sessions.authenticate(token, false);
        Supplier<T> authorized = () -> {
            grants.stabilizeGrants();
            if (!actor.equals(sessions.authenticate(token, false))) throw new ApiException(CommonErrorCode.FORBIDDEN);
            return work.apply(authority.require(actor, permission));
        };
        // A collection query uses the stable QUERY target, never raw filter values. Passive reads stay unaudited.
        if (target == null) return tx.execute(status -> authorized.get());
        String type = kind.name() + "_LOG";
        return commands.execute(tx, permission, command -> {
            T result = authorized.get();
            operations.inTransaction(new OperationAudit(actor, permission, type, target,
                    true, "OK", MDC.get("traceId"), Instant.now(), command, null));
            return result;
        }, failure -> {
            try {
                operations.failureIndependently(new OperationAudit(actor, permission, type, target,
                        false, OperationAudit.failure(failure), MDC.get("traceId"), Instant.now()));
            } catch (RuntimeException unavailable) {
                LoggerFactory.getLogger(LogManagement.class).warn(messages.resolve("audit.message.log.failure", permission));
            }
            return failure;
        });
    }
}
