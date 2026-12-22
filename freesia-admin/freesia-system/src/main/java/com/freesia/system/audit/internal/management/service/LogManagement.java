package com.freesia.system.audit.internal.management.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.internal.management.mapper.LogDeletion;
import com.freesia.framework.security.AuthenticatedSessionSource;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogOptions;
import com.freesia.system.audit.internal.management.dto.LogPage;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import com.freesia.system.audit.internal.management.query.LogQueries;
import com.freesia.system.audit.internal.operation.dto.OperationObservation;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

@Component
public final class LogManagement {
    private final AuthenticatedSessionSource sessions;
    private final AuditAuthority authority;
    private final GlobalResourceAccess grants;
    private final LogQueries queries;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final RuntimeLogMessages messages;
    private final LogDeletion deletion;

    public LogManagement(AuthenticatedSessionSource sessions, AuditAuthority authority, GlobalResourceAccess grants,
                         LogQueries queries, PlatformTransactionManager manager, ApplicationEventPublisher events,
                         RuntimeLogMessages messages, LogDeletion deletion) {
        this.deletion = deletion;
        this.sessions = sessions;
        this.authority = authority;
        this.grants = grants;
        this.queries = queries;
        this.tx = new TransactionTemplate(manager);
        this.events = events;
        this.messages = messages;
    }

    public LogPage list(String token, LogKind kind, Map<String, String> params) {
        boolean search = "true".equals(params.get("__operationLogQuery")) || params.keySet().stream()
                .anyMatch(key -> !Set.of("current", "size", "cursor", "__operationLogQuery").contains(key));
        return execute(token, kind, "query", search, List.of(), scope -> queries.list(kind, scope, params));
    }

    public LogOptions options(String token, LogKind kind) {
        return execute(token, kind, "query", false, List.of(), scope -> queries.options(kind, scope));
    }

    public List<Integer> statuses(String token) {
        return execute(token, LogKind.API, "query", false, List.of(), queries::statuses);
    }

    public int delete(String token, LogKind kind, List<UUID> ids) {
        boolean valid = ids != null && !ids.isEmpty() && ids.size() <= 200 && ids.stream().noneMatch(Objects::isNull)
                && new HashSet<>(ids).size() == ids.size();
        return execute(token, kind, "delete", true, valid ? ids : List.of(), scope -> {
            if (!valid) throw new ApiException(CommonErrorCode.BAD_REQUEST);
            queries.lockSelection(kind, scope, ids);
            int count = deletion.selected(kind, ids);
            if (count != ids.size()) throw new ApiException(CommonErrorCode.CONFLICT);
            return count;
        });
    }

    public long clear(String token, LogKind kind, Map<String, String> params) {
        return execute(token, kind, "clean", true, List.of(), scope -> {
            if (!scope.all()) throw new ApiException(CommonErrorCode.FORBIDDEN);
            if (!params.equals(Map.of("confirm", "true"))) throw new ApiException(CommonErrorCode.BAD_REQUEST);
            return deletion.all(kind);
        });
    }

    public LogRecord.Detail detail(String token, LogKind kind, UUID id) {
        return execute(token, kind, "query", true, List.of(id), scope -> queries.detail(kind, scope, id));
    }

    public List<OperationObservation> observations(String token, UUID target) {
        return execute(token, LogKind.OPERATION, "query", true, List.of(), scope -> queries.observations(scope, target));
    }

    private <T> T execute(String token, LogKind kind, String operation, boolean audited, List<UUID> targets,
                          Function<com.freesia.framework.security.DataRange, T> work) {
        String permission = kind.permission(operation);
        UUID actor = sessions.authenticate(token, false);
        try {
            return tx.execute(status -> {
                grants.lockGrants(!"query".equals(operation));
                if (!actor.equals(sessions.authenticate(token, false))) throw new ApiException(CommonErrorCode.FORBIDDEN);
                var scope = authority.require(actor, permission);
                T result = work.apply(scope);
                if (audited) record(actor, kind, permission, targets, null);
                return result;
            });
        } catch (RuntimeException failure) {
            if (audited) {
                try { record(actor, kind, permission, targets, failure); }
                catch (RuntimeException unavailable) {
                    LoggerFactory.getLogger(LogManagement.class).warn(messages.resolve("audit.message.log.failure", permission));
                }
            }
            throw failure;
        }
    }

    private void record(UUID actor, LogKind kind, String permission, List<UUID> targets, RuntimeException failure) {
        String code = failure == null ? "OK" : failure instanceof ApiException api
                ? Integer.toString(api.errorCode().code()) : "INTERNAL_ERROR";
        // A collection query has no individual row id. Keep its stable scope, never the raw filter values.
        String collection = permission.endsWith(":clean") ? "ALL" : permission.endsWith(":query") ? "QUERY" : "SELECTION";
        var ids = targets.isEmpty() ? List.of(collection) : targets.stream().map(UUID::toString).toList();
        for (String id : ids) {
            events.publishEvent(new OperationAudit(actor, permission, kind.name() + "_LOG",
                    id, failure == null, code, MDC.get("traceId"), Instant.now()));
        }
    }
}
