package com.freesia.system.audit.internal.lifecycle.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ArchiveScheduleTest {
    private static final Instant CUTOFF = Instant.parse("2026-01-01T03:00:00Z");

    @Test
    void beforeCutoffOnlyThePreviousDayIsDue() {
        Instant now = CUTOFF.minusNanos(1);
        assertThat(ArchiveSchedule.lastScheduledDate(now)).isEqualTo(LocalDate.of(2025, 12, 31));
        assertThat(ArchiveSchedule.nextCleanup(now)).isEqualTo(CUTOFF);
    }

    @Test
    void cutoffIsInclusiveForCatchUpAndExclusiveForNextCleanup() {
        LocalDate today = LocalDate.of(2026, 1, 1);
        assertThat(ArchiveSchedule.scheduledAt(today)).isEqualTo(CUTOFF);
        assertThat(ArchiveSchedule.lastScheduledDate(CUTOFF)).isEqualTo(today);
        assertThat(ArchiveSchedule.lastScheduledDate(CUTOFF.plusSeconds(3600))).isEqualTo(today);
        assertThat(ArchiveSchedule.nextCleanup(CUTOFF)).isEqualTo(Instant.parse("2026-01-02T03:00:00Z"));
    }
}
