package com.freesia.system.audit.api;

import java.util.Set;
import java.util.UUID;

/** IAM owns both current use rights and snapshots taken when an event is recorded. */
public interface AuditAuthority {
    record Scope(UUID actor, boolean all, boolean self, Set<UUID> organizations) {
        public Scope { organizations = Set.copyOf(organizations); }
    }
    record Subject(UUID accountId, String username, UUID organizationId, String sessionId) {}
    Scope require(UUID actor, String permission);
    Subject snapshot(UUID accountId);
}
