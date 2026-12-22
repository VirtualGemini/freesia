package com.freesia.system.file.api;

import com.freesia.framework.security.DataRange;
import java.util.UUID;

public interface FileAuthority {
    record Scope(UUID organization, DataRange range) {}
    /** Revalidate an operation already in progress, without permitting an automatic replay. */
    void recheckAfterTransfer(String token, UUID actor);
    UUID activeOrganization(UUID actor);
    Scope require(UUID actor, String permission);
}
