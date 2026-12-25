package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationContext;
import com.freesia.system.audit.api.OperationTransactions;
import com.freesia.system.audit.api.Creator;
import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.framework.security.AuthenticatedSessionSource;
import com.freesia.framework.security.AuthorizationSource;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.audit.api.ArchiveStorage;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.internal.lifecycle.dto.ArchiveError;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.*;
import com.freesia.system.audit.internal.lifecycle.mapper.ArchiveWrites;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries;
import com.freesia.system.audit.internal.management.dto.LogKind;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

@Component
public final class ArchiveService {
    private static final String SETTINGS = "settings:log:";
    private static final String RECORDS = "system:log:archive:";
    private final AuthenticatedSessionSource sessions;
    private final AuthorizationSource rights;
    private final GlobalResourceAccess grants;
    private final AuditAuthority authority;
    private final OperationAudits operations;
    private final OperationTransactions commands;
    private final ArchiveQueries queries;
    private final ArchiveWrites writes;
    private final ArchiveStorage storage;
    private final ArchiveFiles files;
    private final TransactionTemplate transaction;
    private final RuntimeLogMessages messages;

    public ArchiveService(AuthenticatedSessionSource sessions, AuthorizationSource rights, GlobalResourceAccess grants,
                          AuditAuthority authority, OperationAudits operations, OperationTransactions commands,
                          RuntimeLogMessages messages, ArchiveQueries queries,
                          ArchiveWrites writes, ArchiveStorage storage, ArchiveFiles files, PlatformTransactionManager manager) {
        this.sessions = sessions; this.rights = rights; this.grants = grants; this.authority = authority;
        this.operations = operations;
        this.commands = commands;
        this.messages = messages; this.queries = queries; this.writes = writes; this.storage = storage; this.files = files;
        transaction = new TransactionTemplate(manager);
    }
    public LogSettings settings(String token) {
        return execute(token, SETTINGS + "query", null, actor -> new LogSettings(
                queries.policy(false), storage.destinations(), ArchiveSchedule.nextCleanup(Instant.now())));
    }
    public boolean retention(String token, Integer days) {
        return execute(token, SETTINGS + "retention", "global", actor -> {
            if (days == null || days < 180 || days >= queries.policy(true).cleanupDays()) throw ArchiveError.POLICY.error();
            return saved(writes.retention(days));
        });
    }
    public boolean cleanup(String token, Integer days, Boolean enabled) {
        return execute(token, SETTINGS + "cleanup", "global", actor -> {
            if (enabled == null || days == null || days > 365000 || days <= queries.policy(true).retentionDays())
                throw ArchiveError.POLICY.error();
            return saved(writes.cleanup(enabled, days));
        });
    }
    public boolean destination(String token, UUID config, Boolean required) {
        return execute(token, SETTINGS + "archive", "global", actor -> {
            queries.policy(true);
            if (required == null || (config != null || required) && storage.enabled(config) == null)
                throw ArchiveError.DESTINATION.error();
            return saved(writes.destination(config, required));
        });
    }
    private static boolean saved(int rows) {
        if (rows != 1) throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        return true;
    }
    public ArchivePreview preview(String token, LogKind kind, ArchivePeriod period) {
        return execute(token, kind.permission("archive"), null, actor -> {
            grants.requirePermission(actor, kind.permission("query"));
            var window = period.resolve(authority.timeZone(actor).orElse(null));
            var config = queries.policy(false).configId();
            var target = storage.enabled(config);
            return new ArchivePreview(target, config != null, target == null ? 0 : queries.remaining(kind, window), queries.active(kind, window));
        });
    }
    public UUID create(String token, LogKind kind, ArchivePeriod period, UUID config) {
        UUID id = queries.allocate();
        return executeJob(token, kind.permission("archive"), id, actor -> {
            grants.requirePermission(actor, kind.permission("query"));
            var window = period.resolve(authority.timeZone(actor).orElse(null));
            if (config == null || !config.equals(queries.policy(true).configId())) throw ArchiveError.DESTINATION.error();
            enqueue(id, kind, window, config, Creator.forActor(authority, actor));
            return new Audited<>(id, ArchiveAudit.snapshot(queries.job(id)));
        });
    }
    /** Caller holds the singleton policy lock, serializing overlapping jobs against cleanup and other submissions. */
    void enqueue(UUID id, LogKind kind, Window window, UUID config, Creator creator) {
        var target = storage.enabled(config);
        if (target == null) throw ArchiveError.DESTINATION.error();
        if (queries.active(kind, window)) throw ArchiveError.BUSY.error();
        long count = queries.remaining(kind, window);
        if (count == 0) throw ArchiveError.EMPTY.error();
        saved(writes.enqueue(id, kind.key, window, config, target.name(), creator, count));
    }
    public ArchivePage list(String token, ArchiveFilter filter) {
        return execute(token, RECORDS + "query", null, actor -> {
            var allowed = rights.permissionsOf(actor);
            var kinds = Arrays.stream(LogKind.values()).filter(k -> allowed.contains(k.permission("query"))).map(k -> k.key).toList();
            return queries.list(filter, kinds);
        });
    }
    public ArchiveDetail detail(String token, UUID id) {
        return executeJob(token, RECORDS + "query", id, actor -> {
            var job = authorized(actor, id);
            return new Audited<>(new ArchiveDetail(job, queries.volumes(id)), ArchiveAudit.snapshot(job));
        });
    }
    public boolean retry(String token, UUID id) {
        return executeJob(token, RECORDS + "retry", id, actor -> {
            var policy = queries.policy(true);
            var job = authorized(actor, id);
            grants.requirePermission(actor, job.type().permission("archive"));
            if (!"FAILED".equals(job.state()) || queries.active(job.type(), job.window())) throw ArchiveError.BUSY.error();
            var target = storage.enabled(policy.configId());
            if (target == null) throw ArchiveError.DESTINATION.error();
            if (job.processed() == 0 && queries.remaining(job.type(), job.window()) == 0) throw ArchiveError.EMPTY.error();
            if (writes.retry(id, target.id(), target.name(), actor) != 1) throw ArchiveError.BUSY.error();
            return new Audited<>(true, ArchiveAudit.snapshot(queries.job(id)));
        });
    }
    public byte[] download(String token, UUID id, int part) {
        Function<ArchiveJob,ArchiveVolume> check = job -> {
            if (!List.of("DONE", "FAILED").contains(job.state())) throw ArchiveError.BUSY.error();
            return queries.volumes(id).stream().filter(v -> v.part() == part && v.valid()).findFirst()
                    .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
        };
        String permission = RECORDS + "download";
        UUID requester = sessions.authenticate(token, false);
        ArchiveVolume volume;
        byte[] data;
        try {
            volume = transaction.execute(status -> withGrant(token, requester, permission,
                    actor -> check.apply(authorized(actor, id))));
            data = files.verified(volume);
        } catch (RuntimeException failed) {
            recordFailure(requester, permission, id.toString(), failed);
            throw failed;
        }
        return execute(token, requester, permission, id.toString(), actor -> {
            var job = authorized(actor, id);
            if (!volume.equals(check.apply(job))) throw ArchiveError.BUSY.error();
            return new Audited<>(data, ArchiveAudit.snapshot(job, volume));
        });
    }
    private ArchiveJob authorized(UUID actor, UUID id) {
        grants.requirePermission(actor, RECORDS + "query");
        var job = queries.job(id);
        grants.requirePermission(actor, job.type().permission("query"));
        return job;
    }
    private record Audited<T>(T value, OperationContext context) {}

    private <T> T executeJob(String token, String permission, UUID id, Function<UUID,Audited<T>> action) {
        return execute(token, sessions.authenticate(token, false), permission, id.toString(), action);
    }
    private <T> T execute(String token, String permission, String target, Function<UUID,T> action) {
        UUID actor = sessions.authenticate(token, false);
        if (target == null) return transaction.execute(status -> withGrant(token, actor, permission, action));
        return execute(token, actor, permission, target, user -> new Audited<>(action.apply(user), null));
    }
    private <T> T withGrant(String token, UUID actor, String permission, Function<UUID,T> action) {
        grants.stabilizeGrants();
        if (!actor.equals(sessions.authenticate(token, false))) throw new ApiException(CommonErrorCode.FORBIDDEN);
        grants.requirePermission(actor, permission);
        return action.apply(actor);
    }
    private <T> T execute(String token, UUID actor, String permission, String target, Function<UUID,Audited<T>> action) {
        return commands.execute(transaction, permission, command -> {
            var result = withGrant(token, actor, permission, action);
            operations.inTransaction(new OperationAudit(actor, permission, targetType(permission), target,
                    true, "OK", MDC.get("traceId"), Instant.now(), command, null), result.context());
            return result.value();
        }, failure -> {
            recordFailure(actor, permission, target, failure);
            return failure;
        });
    }

    private void recordFailure(UUID actor, String permission, String target, RuntimeException failure) {
        try {
            operations.failureIndependently(new OperationAudit(actor, permission, targetType(permission), target,
                    false, permission.startsWith(SETTINGS) ? "FAILED" : OperationAudit.failure(failure),
                    MDC.get("traceId"), Instant.now()));
        } catch (RuntimeException unavailable) {
            LoggerFactory.getLogger(ArchiveService.class).warn(messages.resolve("audit.message.log.failure", permission));
        }
    }

    private static String targetType(String permission) {
        return permission.startsWith(SETTINGS) ? "LOG_SETTINGS" : "LOG_ARCHIVE";
    }
}
