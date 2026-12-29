package com.freesia.system.notification.internal.record.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailResult.Acceptance;
import com.freesia.system.notification.api.MailResult.Result;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MailRecord(UUID id, MailPurpose purpose, String language, Instant createdAt, Instant finishedAt,
                         Result result, Acceptance acceptance, boolean recordConfirmed, Integer attemptCount,
                         UUID accountId, String accountName, List<Target> targets) {
    public record Target(String code, String role, String address, String result) {}
    public record Attempt(UUID accountId, String accountName, Instant startedAt, Instant finishedAt,
                          Result result, String safeReason, List<Target> targets) {}
    @Schema(name = "MailRecordDetail")
    public record Detail(@JsonUnwrapped MailRecord summary, List<Attempt> attempts) {}
    @Schema(name = "MailRecordPage")
    public record Page(List<MailRecord> records, long total, int page, int size, long pages, String nextCursor) {}
}
