package com.freesia.system.audit.internal.lifecycle.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;

final class ArchiveSchedule {
    private static final LocalTime CLEANUP_UTC = LocalTime.of(3, 0);

    private ArchiveSchedule() {}

    static LocalDate lastScheduledDate(Instant now) {
        var utc = now.atOffset(ZoneOffset.UTC);
        return utc.toLocalTime().isBefore(CLEANUP_UTC) ? utc.toLocalDate().minusDays(1) : utc.toLocalDate();
    }

    static Instant nextCleanup(Instant now) {
        return scheduledAt(lastScheduledDate(now).plusDays(1));
    }

    static Instant scheduledAt(LocalDate date) {
        return date.atTime(CLEANUP_UTC).toInstant(ZoneOffset.UTC);
    }
}
