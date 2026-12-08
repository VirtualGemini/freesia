package com.freesia.system.iam.internal.security.dto;

import java.util.UUID;

/** Only passed between IAM queries and security use cases. Never returned by a controller. */
public record SecurityRecord(UUID accountId, String username, String language, String passwordHash,
                             long sessionVersion, SecurityState state, String cipher, String keyVersion) {
    @Override public String toString() { return "SecurityRecord[redacted]"; }
}
