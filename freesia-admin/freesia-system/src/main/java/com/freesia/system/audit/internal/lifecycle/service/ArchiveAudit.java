package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.OperationContext;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.ArchiveJob;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.ArchiveVolume;

import java.time.Instant;
import java.util.UUID;

/** Background facts belong to the job, never to the administrator who submitted it. */
final class ArchiveAudit {
    private ArchiveAudit() {}

    static OperationContext snapshot(ArchiveJob job) {
        return snapshot(job, null);
    }

    static OperationContext snapshot(ArchiveJob job, ArchiveVolume volume) {
        return new OperationContext.Archive(job.type().name(), job.actorId() == null ? "AUTO" : "MANUAL",
                job.startAt(), job.endAt(), job.configName(), job.expected(), job.processed(),
                volume == null ? null : volume.part(), volume == null ? null : volume.records(), job.failure());
    }

    static OperationAudit system(String action, UUID job, String outcome, UUID command) {
        return new OperationAudit(null, action, "LOG_ARCHIVE", job.toString(), "OK".equals(outcome), outcome,
                null, Instant.now(), command, null);
    }
}
