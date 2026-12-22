package com.freesia.system.audit.api;

import com.freesia.framework.security.DataRange;
import java.util.Optional;
import java.util.UUID;

/** IAM owns both current use rights and snapshots taken when an event is recorded. */
public interface AuditAuthority {
    record Subject(UUID accountId, String username, UUID organizationId, String sessionId) {}
    DataRange require(UUID actor, String permission);
    Subject snapshot(UUID accountId);
    Optional<String> timeZone(UUID accountId);
}
