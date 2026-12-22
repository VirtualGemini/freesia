package com.freesia.framework.security;

import java.util.UUID;

/** Authoritative access to shared resources. Locking and function checks are owned by IAM. */
public interface GlobalResourceAccess {
    void requirePermission(UUID account, String permission);

    /** Serialize with changes to grants; call only inside the same transaction as the protected work. */
    void lockGrants(boolean writing);
}
