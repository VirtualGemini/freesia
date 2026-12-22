package com.freesia.system.audit.internal.lifecycle.dto;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.api.ArchiveStorage.Destination;
import com.freesia.system.audit.internal.management.dto.LogKind;

import java.time.*;
import java.util.List;
import java.util.UUID;

public final class Archives {
    private Archives() {}
    public record LogPolicy(int retentionDays, boolean cleanupEnabled, int cleanupDays, UUID configId,
                         boolean autoArchive, LocalDate lastRun) {}
    public record LogSettings(LogPolicy policy, List<Destination> destinations) {}
    public record Window(Instant start, Instant end) {
        public Window {
            if (start == null || end == null || !start.isBefore(end)) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        }
        public static Window completeDates(LocalDate from, LocalDate to) {
            if (from == null || to == null || from.getYear() < 1 || !to.isBefore(LocalDate.now(ZoneOffset.UTC)))
                throw new ApiException(CommonErrorCode.BAD_REQUEST);
            return new Window(from.atStartOfDay().toInstant(ZoneOffset.UTC), to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
    }
    public record ArchivePreview(Destination destination, boolean configured, long count, boolean busy) {}
    public record ArchiveJob(UUID id, String kind, Instant startAt, Instant endAt, UUID configId, String configName,
                      UUID actorId, String username, UUID retryActor, String state, long expected, long processed, long sizeBytes,
                      Instant createdAt, Instant finishedAt, String failure) {
        public Window window() { return new Window(startAt, endAt); }
        public LogKind type() { return LogKind.from(kind); }
    }
    public record ArchiveVolume(UUID objectId, UUID archiveId, int part, int records, int sizeBytes, String sha256, boolean valid) {}
    public record ArchiveDetail(ArchiveJob job, List<ArchiveVolume> volumes) {}
    public record ArchivePage(List<ArchiveJob> records, long total, int current, int size) {}
    public record ArchiveFilter(Integer current, Integer size, String id, String kind, String mode, String state,
                         Instant start, Instant end, Instant createdStart, Instant createdEnd) {}
}
