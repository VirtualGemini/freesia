package com.freesia.system.audit.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;

/** Closed set of immutable audit snapshots. Never accept an arbitrary map, request or exception. */
public sealed interface OperationContext {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Archive(String logKind, String mode, Instant startAt, Instant endAt, String storageName,
                   long expectedRecords, long processedRecords, Integer part, Integer records,
                   String failureReason) implements OperationContext {
        private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}\\p{M} ._()（）-]{1,100}");

        public Archive {
            if (logKind == null || mode == null || startAt == null || endAt == null
                    || !Set.of("LOGIN", "OPERATION", "API").contains(logKind) || !Set.of("MANUAL", "AUTO").contains(mode)
                    || !startAt.isBefore(endAt) || expectedRecords < 1 || processedRecords < 0
                    || (part == null) != (records == null) || part != null && (part < 1 || records < 1)
                    || failureReason != null && !Set.of("DISABLED", "WRITE", "CORRUPT").contains(failureReason)) {
                throw new IllegalArgumentException("Invalid archive audit snapshot");
            }
            // A legacy destination label may contain a URL or credentials. Omit it, never block the job.
            if (storageName != null && (storageName.isBlank() || !NAME.matcher(storageName).matches())) storageName = null;
        }
    }
}
