package com.freesia.system.iam.internal.security.dto;

import java.time.Instant;
import java.util.UUID;

/** Non-secret authoritative state shared with the IAM authentication capability. */
public record SecurityState(UUID accountId, String securityEmail, Instant emailVerifiedAt,
                            Instant emailLoginVerifiedAt, boolean emailMfa, boolean totpEnabled,
                            UUID bindingId, long securityVersion, int recoveryRemaining, Instant lastPasswordChangeAt) {
    public boolean hasFactor() { return emailMfa || totpEnabled; }
    public boolean emailLoginEligible() { return securityEmail != null && emailVerifiedAt != null && emailLoginVerifiedAt != null; }
}
