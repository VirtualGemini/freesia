package com.freesia.system.audit.api;

import java.util.UUID;

/** Verify a single audit fact after a write outcome is uncertain, without exposing the log. */
public interface OperationReceipts {
    boolean confirms(UUID correlation, String action, String outcome);
}
