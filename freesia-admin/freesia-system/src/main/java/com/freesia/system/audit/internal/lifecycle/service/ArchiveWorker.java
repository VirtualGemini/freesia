package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.OperationError;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationTransactions;
import com.freesia.system.audit.api.Creator;
import com.freesia.common.audit.OperationAudit;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.api.ArchiveStorage;
import com.freesia.system.audit.internal.lifecycle.dto.ArchiveError;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.*;
import com.freesia.system.audit.internal.lifecycle.mapper.ArchiveWrites;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries.Candidate;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import com.freesia.system.audit.internal.management.query.LogQueries;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** The queue and schedule watermark are durable. Network I/O never holds a database transaction. */
@Component
@ConditionalOnWebApplication
public final class ArchiveWorker {
    private static final int BATCH = 1000;
    private final AtomicBoolean running = new AtomicBoolean();
    private final CleanupRetry retry = new CleanupRetry();
    private final ArchiveQueries queries;
    private final ArchiveWrites writes;
    private final LogQueries logs;
    private final ArchiveStorage storage;
    private final ArchiveService service;
    private final ArchiveFiles files;
    private final OperationAudits operations;
    private final OperationTransactions commands;
    private final RuntimeLogMessages messages;
    private final TransactionTemplate tx;

    ArchiveWorker(ArchiveQueries queries, ArchiveWrites writes, LogQueries logs, ArchiveStorage storage,
                  ArchiveService service, ArchiveFiles files, OperationAudits operations, OperationTransactions commands,
                  RuntimeLogMessages messages, PlatformTransactionManager manager) {
        this.queries = queries; this.writes = writes; this.logs = logs; this.storage = storage;
        this.service = service; this.files = files; this.operations = operations;
        this.commands = commands; this.messages = messages;
        tx = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelay = 5000, initialDelayString = "${freesia.audit.worker-delay:5000}")
    void poll() {
        if (!running.compareAndSet(false, true)) return;
        Thread.startVirtualThread(() -> {
            try {
                runNext();
                pollCleanup(Instant.now());
            } catch (RuntimeException unavailable) {
                LoggerFactory.getLogger(ArchiveWorker.class).error(messages.resolve("audit.message.log.worker"));
            } finally { running.set(false); }
        });
    }

    public void runNext() {
        UUID lease = UUID.randomUUID();
        var job = tx.execute(status -> queries.next().filter(j -> writes.claim(j.id(), lease) == 1).orElse(null));
        if (job == null) return;
        try {
            LogRecord cursor = null;
            while (true) {
                var rows = logs.archive(job.type(), job.startAt(), job.endAt(), cursor, BATCH);
                if (rows.isEmpty()) break;
                files.store(job, lease, rows);
                cursor = rows.getLast().summary();
            }
            String action = job.type().auditAction("archive-complete");
            commands.execute(tx, action, command -> {
                if (writes.finish(job.id(), lease, "DONE", null) != 1) throw ArchiveError.BUSY.error();
                operations.inTransaction(ArchiveAudit.system(action, job.id(), "OK", command),
                        ArchiveAudit.snapshot(queries.job(job.id())));
                return null;
            }, failure -> failure);
        } catch (IOException | RuntimeException failure) {
            if (failure instanceof ApiException api && api.errorCode() == OperationError.UNCONFIRMED) throw api;
            String reason = storage.enabled(job.configId()) == null ? "DISABLED" : "WRITE";
            tx.executeWithoutResult(status -> {
                if (writes.finish(job.id(), lease, "FAILED", reason) == 1) {
                    operations.inTransaction(ArchiveAudit.system(job.type().auditAction("archive-failed"),
                            job.id(), "ARCHIVE_" + reason, UUID.randomUUID()), ArchiveAudit.snapshot(queries.job(job.id())));
                }
            });
        }
    }

    // Only the single polling thread manages backoff. It never delays the durable archive queue.
    void pollCleanup(Instant now) {
        if (!retry.due(now)) return;
        LocalDate date = ArchiveSchedule.lastScheduledDate(now);
        try {
            var last = queries.policy(false).lastRun();
            if ((last == null || last.isBefore(date)) && cleanup(date) == Result.BLOCKED) {
                retry.defer(now);
                return;
            }
            retry.reset();
        } catch (RuntimeException unavailable) {
            // Includes missing failure audits, uncertain commits and failed watermark updates.
            retry.defer(now);
            throw unavailable;
        }
    }

    /** Daily 03:00 UTC cutoff, including one catch-up after downtime. Never exposed as an HTTP operation. */
    public void scheduled(LocalDate date) {
        if (!ArchiveSchedule.scheduledAt(date).isAfter(Instant.now())) cleanup(date);
    }

    private Result cleanup(LocalDate date) {
        Instant run = ArchiveSchedule.scheduledAt(date);
        Result outcome = Result.FINISHED;
        for (var kind : LogKind.values()) {
            try {
                Result result = Result.MORE;
                for (int n = 0; n < 16 && result == Result.MORE; n++) result = batch(kind, run);
                if (result == Result.BLOCKED) outcome = Result.BLOCKED;
                else if (result != Result.FINISHED && outcome == Result.FINISHED) outcome = Result.WAITING;
            } catch (RuntimeException failed) {
                if (failed instanceof ApiException api && api.errorCode() == OperationError.UNCONFIRMED) throw api;
                outcome = Result.BLOCKED;
                auditCleanup(kind, date.toString(), null);
            }
        }
        if (outcome == Result.FINISHED) tx.executeWithoutResult(status -> {
            var last = queries.policy(true).lastRun();
            if ((last == null || last.isBefore(date)) && writes.completed(date) != 1) throw ArchiveError.BUSY.error();
        });
        return outcome;
    }
    private enum Result { FINISHED, WAITING, MORE, BLOCKED }
    private Result batch(LogKind kind, Instant run) {
        LogPolicy policy = queries.policy(false);
        if (!policy.cleanupEnabled()) return Result.FINISHED;
        Instant end = run.minus(Duration.ofDays(policy.cleanupDays()));
        var rows = queries.expired(kind, end);
        if (rows.isEmpty()) return Result.FINISHED;
        if (policy.autoArchive()) {
            if (storage.enabled(policy.configId()) == null) throw ArchiveError.DESTINATION.error();
            var failed = queries.failedAutomatic(kind, end);
            if (failed.isPresent()) {
                var job = failed.get();
                if (!job.finishedAt().isBefore(run)) return Result.BLOCKED;
                return automatic(kind.auditAction("archive-retry"), job.id(), receipt -> {
                    if (!policy.equals(queries.policy(true)) || queries.active(kind, job.window())) return Result.WAITING;
                    var target = storage.enabled(policy.configId());
                    if (target == null) throw ArchiveError.DESTINATION.error();
                    if (writes.retry(job.id(), target.id(), target.name(), null) != 1) throw ArchiveError.BUSY.error();
                    operations.inTransaction(receipt, ArchiveAudit.snapshot(queries.job(job.id())));
                    return Result.WAITING;
                });
            }
            if (rows.stream().anyMatch(row -> row.objectId() == null)) {
                UUID id = queries.allocate();
                return automatic(kind.auditAction("archive-auto"), id, receipt -> {
                    if (!policy.equals(queries.policy(true))) return Result.WAITING;
                    var first = queries.earliest(kind, end);
                    if (first.isEmpty()) return Result.FINISHED;
                    var window = new Window(first.get(), end);
                    if (queries.active(kind, window)) return Result.WAITING;
                    service.enqueue(id, kind, window, policy.configId(), Creator.SYSTEM);
                    operations.inTransaction(receipt, ArchiveAudit.snapshot(queries.job(id)));
                    return Result.WAITING;
                });
            }
            for (var object : rows.stream().map(Candidate::objectId).distinct().toList()) {
                var volume = queries.volume(object);
                var job = queries.job(volume.archiveId());
                if ("FAILED".equals(job.state())) return Result.BLOCKED;
                if (!"DONE".equals(job.state())) return Result.WAITING;
                files.verified(volume);
            }
        }
        return commands.execute(tx, kind.auditAction("cleanup"), command -> {
            if (!policy.equals(queries.policy(true)) || !rows.equals(queries.expired(kind, end))) return Result.WAITING;
            var first = queries.earliest(kind, end);
            if (first.isEmpty()) return Result.FINISHED;
            if (queries.active(kind, new Window(first.get(), end))) return Result.WAITING;
            if (policy.autoArchive() && storage.enabled(policy.configId()) == null) throw ArchiveError.DESTINATION.error();
            var ids = rows.stream().map(Candidate::id).toList();
            int count = writes.expire(kind, ids, end);
            if (count != ids.size()) throw ArchiveError.BUSY.error();
            long covered = rows.stream().filter(row -> row.objectId() != null).count();
            if (writes.forget(kind.key, ids) != covered) throw ArchiveError.INTEGRITY.error();
            auditCleanup(kind, Integer.toString(count), command);
            return count < BATCH ? Result.FINISHED : Result.MORE;
        }, failure -> failure);
    }
    private Result automatic(String action, UUID id, Function<OperationAudit, Result> work) {
        return commands.execute(tx, action, command -> work.apply(ArchiveAudit.system(action, id, "OK", command)), failure -> {
            operations.failureIndependently(ArchiveAudit.system(action, id, OperationAudit.failure(failure), null));
            return failure;
        });
    }
    private void auditCleanup(LogKind kind, String target, UUID command) {
        boolean success = command != null;
        var fact = new OperationAudit(null, kind.auditAction("cleanup"), kind.name() + "_LOG", target,
                success, success ? "OK" : "FAILED", null, Instant.now(), command, null);
        if (success) operations.inTransaction(fact);
        else operations.failureIndependently(fact);
    }
}
