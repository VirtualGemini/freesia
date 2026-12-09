package com.freesia.common.audit;

import java.time.Instant;
import java.util.UUID;

/** Synchronously persisted before successful credentials are exposed. Never carries secrets. */
public record LoginAudit(UUID accountId, String username, String sessionId, String eventType,
                         String loginMethod, String stage, boolean success, String outcomeCode,
                         ClientOrigin origin, Instant occurredAt) {
    /** Preserve callers of the original password/session audit contract. */
    public LoginAudit(UUID accountId, String username, String sessionId, String eventType,
                      boolean success, String outcomeCode, ClientOrigin origin, Instant occurredAt) {
        this(accountId, username, sessionId, eventType, "password",
                "LOGOUT".equals(eventType) ? "logout" : "password", success, outcomeCode, origin, occurredAt);
    }
}
