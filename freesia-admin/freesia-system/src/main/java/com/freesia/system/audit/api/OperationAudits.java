package com.freesia.system.audit.api;

import com.freesia.common.audit.OperationAudit;

/** Synchronous writes. A correlated delivery result is a business fact even when delivery failed. */
public interface OperationAudits {
    /** Join the caller's transaction and verify any receipt before returning. Never start a new transaction. */
    void inTransaction(OperationAudit fact);

    /** Commit an uncorrelated rejection independently of the failed business transaction. */
    void failureIndependently(OperationAudit rejection);
}
