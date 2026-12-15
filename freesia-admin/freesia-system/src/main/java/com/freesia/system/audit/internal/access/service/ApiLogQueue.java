package com.freesia.system.audit.internal.access.service;

import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.audit.internal.access.dto.ApiAccess;
import com.freesia.system.audit.internal.access.mapper.ApiLogWrites;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

@Component
public final class ApiLogQueue {
    private final ApiLogWrites writes;
    private final ThreadPoolExecutor pool;
    private final Counter full, failed, stopped, captureFailed;
    private final RuntimeLogMessages messages;
    private final AtomicLong nextWarning = new AtomicLong();

    public ApiLogQueue(ApiLogWrites writes, MeterRegistry registry, RuntimeLogMessages messages,
                       @Value("${freesia.audit.queue-capacity:5000}") int capacity) {
        if (capacity < 1 || capacity > 100000) throw new IllegalArgumentException("Invalid freesia.audit.queue-capacity");
        this.writes = writes;
        this.messages = messages;
        full = registry.counter("freesia.audit.api.queue.full");
        failed = registry.counter("freesia.audit.api.write.failed");
        stopped = registry.counter("freesia.audit.api.shutdown.dropped");
        captureFailed = registry.counter("freesia.audit.api.capture.failed");
        pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity),
                Thread.ofPlatform().daemon().name("api-log-", 0).inheritInheritableThreadLocals(false).factory());
        registry.gauge("freesia.audit.api.queue.depth", pool, executor -> executor.getQueue().size());
    }

    public void offer(ApiAccess access) {
        try {
            pool.execute(() -> {
                try {
                    if (writes.insert(access) != 1) loss(failed);
                } catch (RuntimeException unavailable) {
                    loss(failed);
                }
            });
        } catch (RejectedExecutionException rejected) {
            loss(pool.isShutdown() ? stopped : full);
        }
    }

    public void captureFailed() { loss(captureFailed); }

    private void loss(Counter counter) {
        counter.increment();
        long now = System.currentTimeMillis();
        long next = nextWarning.get();
        if (now >= next && nextWarning.compareAndSet(next, now + 30000)) report();
    }

    private void report() {
        LoggerFactory.getLogger(ApiLogQueue.class).warn(messages.resolve("audit.message.log.loss",
                (long) full.count(), (long) failed.count(), (long) stopped.count(), (long) captureFailed.count()));
    }

    @PreDestroy
    void close() {
        pool.shutdown();
        try {
            if (pool.awaitTermination(5, TimeUnit.SECONDS)) return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        stopped.increment(pool.shutdownNow().size());
        report();
    }
}
