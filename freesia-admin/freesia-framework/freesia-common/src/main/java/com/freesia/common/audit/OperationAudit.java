package com.freesia.common.audit;

import com.freesia.common.error.ApiException;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/** Successes and correlated results join the caller transaction; rejections are recorded independently. */
public record OperationAudit(UUID actorId, String action, String targetType, String targetId,
                             boolean success, String outcomeCode, String traceId, Instant occurredAt,
                             UUID correlationId, String sourceIp) {
    public OperationAudit {
        targetType = target(targetType);
    }

    public static String target(String value) {
        return value == null ? null : value.replace('-', '_').toUpperCase(Locale.ROOT);
    }

    /** Record the specific failure, not a numeric response code shared by multiple causes. */
    public static String failure(Throwable failure) {
        if (!(failure instanceof ApiException api)) return "INTERNAL_ERROR";
        var code = api.errorCode();
        return code instanceof Enum<?> reason ? code.auditPrefix() + reason.name() : "ERROR_" + code.code();
    }

    public OperationAudit(UUID actorId, String action, String targetType, String targetId,
                          boolean success, String outcomeCode, String traceId, Instant occurredAt) {
        this(actorId, action, targetType, targetId, success, outcomeCode, traceId, occurredAt, null, null);
    }
}
