package com.freesia.system.audit.internal.lifecycle.service;

import java.time.Duration;
import java.time.Instant;

/** Per worker, not a second completion watermark. A restart checks the durable policy immediately. */
final class CleanupRetry {
    private static final int MAX_MINUTES = 60;
    private int minutes = 1;
    private Instant next = Instant.MIN;

    boolean due(Instant now) { return !now.isBefore(next); }

    void defer(Instant now) {
        Instant cutoff = ArchiveSchedule.nextCleanup(now);
        Instant attempt = now.plus(Duration.ofMinutes(minutes));
        next = attempt.isBefore(cutoff) ? attempt : cutoff;
        minutes = Math.min(MAX_MINUTES, minutes * 2);
    }

    void reset() {
        minutes = 1;
        next = Instant.MIN;
    }
}
