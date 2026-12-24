package com.freesia.framework.security;

import java.util.UUID;

/** Authoritative access to shared resources. Locking and function checks are owned by IAM. */
public interface GlobalResourceAccess {
    void requirePermission(UUID account, String permission);

    /** Hold grants stable through commit. Acquire before domain locks and recheck permissions afterwards. */
    void stabilizeGrants();

    /** Serialize changes to grants against every protected transaction. Never upgrade a shared lock. */
    void lockGrantChanges();
}
