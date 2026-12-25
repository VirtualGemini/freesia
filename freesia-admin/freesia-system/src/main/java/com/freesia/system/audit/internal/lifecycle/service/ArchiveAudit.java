package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.common.audit.OperationAudit;

import java.time.Instant;
import java.util.UUID;

/** Background facts belong to the job, never to the administrator who submitted it. */
final class ArchiveAudit {
    private ArchiveAudit() {}

    static OperationAudit system(String action, UUID job, String outcome, UUID command) {
        return new OperationAudit(null, action, "LOG_ARCHIVE", job.toString(), "OK".equals(outcome), outcome,
                null, Instant.now(), command, null);
    }
}
