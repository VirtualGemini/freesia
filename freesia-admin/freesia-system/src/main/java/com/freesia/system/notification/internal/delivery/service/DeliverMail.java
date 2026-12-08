package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.api.MailResult.Result;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.management.service.MailAudit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static com.freesia.system.notification.api.MailResult.Acceptance.*;
import static com.freesia.system.notification.internal.delivery.service.MailTransport.*;

@Service
public final class DeliverMail implements MailSender {
    private final MailInputs inputs;
    private final ManagedMailExecutor executor;
    private final DeliveryLedger records;
    private final MailAudit audit;
    private final AttemptSelection selection;
    private final MailTransport transport;

    DeliverMail(MailInputs inputs, ManagedMailExecutor executor, DeliveryLedger records, MailAudit audit,
                AttemptSelection selection, MailTransport transport) {
        this.inputs = inputs; this.executor = executor; this.records = records; this.audit = audit;
        this.selection = selection; this.transport = transport;
    }

    @Override public MailResult send(MailRequest request) { return sync(request, null); }

    @Override public MailResult test(UUID accountId, String to, String language, MailSource source) {
        if (accountId == null || to == null) throw MailInputs.invalid();
        boolean zh = "zh".equals(language);
        var request = new MailRequest(MailPurpose.ACCOUNT_TEST, language, List.of(to), List.of(), List.of(),
                zh ? "Freesia 邮件试发" : "Freesia SMTP test", zh ? "这是一封 SMTP 配置测试邮件。" : "This message tests the SMTP configuration.",
                null, Map.of(), List.of(), source);
        return sync(request, accountId);
    }

    private MailResult sync(MailRequest request, UUID specified) {
        requireNoCallerTransaction();
        try (var slot = executor.reserve(false)) {
            Job job = audited(request, specified, false);
            admit(job, false);
            return run(job);
        }
    }

    @Override public CompletionStage<MailResult> sendAsync(MailRequest request) {
        requireNoCallerTransaction();
        var slot = executor.reserve(true);
        boolean enqueued = false;
        try {
            Job job = audited(request, null, true);
            var task = new ManagedMailExecutor.Task(slot, () -> run(job), () -> stopped(job));
            try {
                executor.enqueue(task); // cannot execute SMTP until the admission transaction has returned
                enqueued = true;
            } catch (ApiException full) {
                records.noAttempt(job.id, NOT_ACCEPTED, Result.NOT_ATTEMPTED);
                throw full;
            }
            try { admit(job, true); }
            catch (RuntimeException failure) { task.denied(failure); throw failure; }
            task.admitted();
            return task.result();
        } finally { if (!enqueued) slot.close(); }
    }

    private static void requireNoCallerTransaction() {
        // Suspending a transaction leaves its PostgreSQL transaction/locks open while SMTP waits.
        // A caller with a transaction must finish it first; never silently send on its uncommitted behalf.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Mail submission requires a completed caller transaction");
        }
    }

    private record Job(UUID id, UUID specified, MailPurpose purpose, MailSource source, Envelope envelope) {
        boolean test() { return specified != null; }
        @Override public String toString() { return "Job[" + id + "]"; }
    }

    private Job audited(MailRequest request, UUID specified, boolean async) {
        var envelope = inputs.prepare(request, specified != null, async);
        UUID id = records.open(request.purpose().name(), request.language(), envelope.targets(),
                specified == null ? null : request.source().actorId());
        try { audit.trigger(id, request.source(), specified != null); }
        catch (RuntimeException noReceipt) {
            records.noAttempt(id, NOT_ACCEPTED, Result.NOT_ATTEMPTED);
            throw noReceipt;
        }
        return new Job(id, specified, request.purpose(), request.source(), envelope);
    }

    private void admit(Job job, boolean async) {
        try { records.admit(job.id, async); }
        catch (RuntimeException unconfirmed) {
            records.noAttempt(job.id, NOT_ACCEPTED, Result.NOT_ATTEMPTED);
            resultAudit(job, Result.NOT_ATTEMPTED);
            throw new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED);
        }
    }

    // One shared budget for original account, retries and backups, adapted from AbstractEmailSender/DefaultRetryPolicy.
    private MailResult run(Job job) {
        int maxAttempts = job.test() || job.purpose.isCode() ? 1 : 3;
        Set<UUID> tried = new HashSet<>();
        UUID sticky = null, previousAttempt = null;
        MailResult previous = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (!executor.mayStartAttempt()) return previous == null ? stopped(job) : previous;
            var ticket = new AtomicReference<DeliveryLedger.Attempt>();
            AttemptSelection.Prepared prepared;
            try {
                prepared = selection.next(job.id, job.specified, job.source.actorId(), sticky, tried, job.envelope.targets().size(), ticket::set);
            } catch (RuntimeException unavailable) {
                boolean confirmed = true;
                // A COMMIT exception isn't permission to send. This invocation never crossed the external gate.
                if (ticket.get() != null) confirmed = records.neverStarted(ticket.get(), job.envelope.targets(), previousAttempt,
                        previous == null ? null : previous.result(), attempt - 1, Result.NOT_ATTEMPTED).confirmed();
                else if (previous == null) confirmed = records.noAttempt(job.id, ACCEPTED, Result.NOT_ATTEMPTED).confirmed();
                if (previous != null) return new MailResult(job.id, ACCEPTED, previous.result(), confirmed, null, attempt - 1);
                resultAudit(job, Result.NOT_ATTEMPTED);
                if (unavailable instanceof ApiException error && (error.errorCode() == MailErrorCode.NO_ACCOUNT
                        || error.errorCode() == MailErrorCode.NOT_FOUND || error.errorCode() == MailErrorCode.SECRET_UNAVAILABLE
                        || error.errorCode() == CommonErrorCode.FORBIDDEN)) throw error;
                throw new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED);
            }
            if (TransactionSynchronizationManager.isActualTransactionActive() || !executor.mayStartAttempt()) {
                var saved = records.neverStarted(prepared.ticket(), job.envelope.targets(), previousAttempt,
                        previous == null ? null : previous.result(), attempt - 1, Result.INTERRUPTED);
                Result result = previous == null ? Result.INTERRUPTED : previous.result();
                return answer(job, result, saved.confirmed(), attempt - 1);
            }
            Instant began = Instant.now();
            Report report;
            try { report = checked(transport.deliver(prepared.account(), prepared.password(), job.envelope), job.envelope); }
            catch (RuntimeException noEvidence) { report = unknown(job.envelope); } // never export the exception chain
            var saved = records.finish(prepared.ticket(), report, began, Instant.now(), attempt);
            Result result = Result.valueOf(report.outcome().name());
            if (!saved.firstWriteClean() || !report.executionEnded() || attempt >= maxAttempts
                    || report.outcome() != Outcome.NOT_ACCEPTED_TEMPORARY) return answer(job, result, saved.confirmed(), attempt);
            previous = new MailResult(job.id, ACCEPTED, result, true, null, attempt);
            previousAttempt = prepared.ticket().id();
            tried.add(prepared.account().id());
            sticky = report.reason() == Reason.ACCOUNT_TEMPORARY ? null : prepared.account().id();
            // Bounded, interruptible backoff; neither a retry hook nor a separate per-account retry loop.
            try { TimeUnit.MILLISECONDS.sleep(50L << (attempt - 1)); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return previous; }
        }
        throw new IllegalStateException("Mail attempt budget exhausted without a result");
    }

    private static Report checked(Report report, Envelope envelope) {
        if (report == null || report.outcome() == null || report.reason() == null
                || report.targets().size() != envelope.targets().size()
                || envelope.targets().stream().anyMatch(t -> !report.targets().containsKey(t.code()))) return unknown(envelope);
        var facts = report.targets().values();
        if ((report.outcome() == Outcome.SMTP_ACCEPTED && !facts.stream().allMatch(v -> v == TargetResult.SMTP_ACCEPTED))
                || ((report.outcome() == Outcome.NOT_ACCEPTED_TEMPORARY || report.outcome() == Outcome.NOT_ACCEPTED_PERMANENT)
                && (facts.contains(TargetResult.SMTP_ACCEPTED) || facts.contains(TargetResult.ACCEPTANCE_UNKNOWN)))) return unknown(envelope);
        return report;
    }

    private static Report unknown(Envelope envelope) {
        return new Report(Outcome.ACCEPTANCE_UNKNOWN, Reason.TRANSPORT_UNKNOWN,
                envelope.targets().stream().collect(Collectors.toMap(Target::code, unused -> TargetResult.ACCEPTANCE_UNKNOWN)), false);
    }
    private MailResult stopped(Job job) {
        return answer(job, Result.INTERRUPTED, records.noAttempt(job.id, ACCEPTED, Result.INTERRUPTED).confirmed(), 0);
    }
    private MailResult answer(Job job, Result result, boolean confirmed, int attempts) {
        return new MailResult(job.id, ACCEPTED, result, confirmed, resultAudit(job, result), attempts);
    }
    private Boolean resultAudit(Job job, Result result) {
        if (!job.test()) return null;
        try { return audit.testResult(job.id, job.source, result.name()); }
        catch (RuntimeException unconfirmed) { return false; } // preserve known SMTP and record facts
    }
}
