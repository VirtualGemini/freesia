package com.freesia.system.audit.api;

import java.util.UUID;

/** Verify the exact fact in the current transaction or read it back after a lost commit acknowledgement. */
public interface OperationReceipts {
    boolean confirms(UUID correlation, String action, String outcome);
}
