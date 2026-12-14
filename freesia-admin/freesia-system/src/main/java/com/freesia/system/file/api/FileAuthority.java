package com.freesia.system.file.api;

import java.util.Set;
import java.util.UUID;

/** IAM evaluates one use permission, never grant permissions, in the current actor context. */
public interface FileAuthority {
    record Scope(UUID actor, UUID organization, boolean all, boolean self, Set<UUID> organizations) {
        public Scope { organizations = Set.copyOf(organizations); }
    }
    /** Revalidate an operation already in progress, without permitting an automatic replay. */
    void recheckAfterTransfer(String token, UUID actor);
    UUID activeOrganization(UUID actor);
    Scope require(UUID actor, String permission);
}
