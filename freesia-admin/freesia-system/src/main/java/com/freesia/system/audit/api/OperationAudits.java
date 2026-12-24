package com.freesia.system.audit.api;

import com.freesia.common.audit.OperationAudit;

/** Synchronous writes. A correlated delivery result is a business fact even when delivery failed. */
public interface OperationAudits {
    /** Join the caller's transaction for a success or a correlated result. Never start a new one. */
    void inTransaction(OperationAudit fact);

    /** Commit an uncorrelated rejection independently of the failed business transaction. */
    void failureIndependently(OperationAudit rejection);
}
