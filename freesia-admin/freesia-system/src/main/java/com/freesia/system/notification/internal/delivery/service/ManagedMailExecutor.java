package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailResult;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;
import java.util.function.Supplier;

/** Adapted from ManagedEmailExecutor: bounded queue and fail-fast admission, never blocking acquire/caller-runs. */
@Component
final class ManagedMailExecutor implements SmartLifecycle {
    private static final int WORKERS = 2, QUEUE = 8, SYNC = 8;
    private final Semaphore asyncSlots = new Semaphore(WORKERS + QUEUE);
    private final Semaphore syncSlots = new Semaphore(SYNC);
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(WORKERS, WORKERS, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE), Thread.ofPlatform().daemon().name("freesia-mail-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    private boolean accepting = true;
    private long deadline;
    private int admitted;

    synchronized Permit reserve(boolean async) {
        Semaphore slots = async ? asyncSlots : syncSlots;
        if (!accepting || !slots.tryAcquire()) throw new ApiException(MailErrorCode.QUEUE_FULL);
        admitted++;
        return new Permit(slots);
    }

    final class Permit implements AutoCloseable {
        private final Semaphore slots;
        private boolean released;
        Permit(Semaphore slots) { this.slots = slots; }
        @Override public void close() {
            synchronized (ManagedMailExecutor.this) {
                if (released) return;
                released = true;
                slots.release();
                admitted--;
                ManagedMailExecutor.this.notifyAll();
            }
        }
    }

    /** This check is the start fence for each attempt, including retries of already admitted messages. */
    synchronized boolean mayStartAttempt() { return accepting || System.nanoTime() - deadline < 0; }

    static final class Task implements Runnable {
        private final CompletableFuture<Void> admitted = new CompletableFuture<>();
        private final CompletableFuture<MailResult> result = new CompletableFuture<>();
        private final Supplier<MailResult> delivery, stopped;
        private final Permit permit;
        Task(Permit permit, Supplier<MailResult> delivery, Supplier<MailResult> stopped) {
            this.permit = permit; this.delivery = delivery; this.stopped = stopped;
        }
        void admitted() { admitted.complete(null); }
        void denied(RuntimeException error) { admitted.completeExceptionally(error); }
        CompletionStage<MailResult> result() { return result.minimalCompletionStage(); }
        @Override public void run() {
            try {
                admitted.get();
                complete(delivery);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                didNotStart();
            } catch (ExecutionException denied) { result.completeExceptionally(denied.getCause()); permit.close(); }
        }
        void didNotStart() {
            admitted.whenCompleteAsync((unused, failure) -> {
                if (failure == null) complete(stopped);
                else { result.completeExceptionally(failure); permit.close(); }
            }, command -> Thread.startVirtualThread(command));
        }
        private void complete(Supplier<MailResult> work) {
            try { result.complete(work.get()); }
            catch (Throwable failure) { result.completeExceptionally(failure); }
            finally { permit.close(); }
        }
    }

    synchronized void enqueue(Task task) {
        if (!accepting) throw new ApiException(MailErrorCode.QUEUE_FULL);
        try { pool.execute(task); }
        catch (RejectedExecutionException full) { throw new ApiException(MailErrorCode.QUEUE_FULL); }
    }

    @Override public void start() { /* No persistent replay on startup. */ }
    @Override public synchronized boolean isRunning() { return accepting; }
    @Override public void stop() {
        synchronized (this) {
            if (!accepting) return;
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            accepting = false;
            pool.shutdown();
            while (admitted > 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                try { TimeUnit.NANOSECONDS.timedWait(this, remaining); }
                catch (InterruptedException interrupted) {
                    deadline = System.nanoTime();
                    Thread.currentThread().interrupt(); break;
                }
            }
        }
        // Returned jobs provably never ran; interruption of a RUNNING job is not such evidence.
        for (Runnable task : pool.shutdownNow()) ((Task) task).didNotStart();
    }
}
