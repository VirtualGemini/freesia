package com.freesia.framework.data;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Database-local PostgreSQL locks, released by commit or rollback, never by returning a pooled connection. */
public record TransactionLock(int resource) {
    // Reserve the two-int FRSA namespace. Resource IDs are stable across processes and releases.
    private static final int NAMESPACE = 0x46525341;

    public void shared(JdbcClient jdbc) {
        acquire(jdbc, "SELECT pg_advisory_xact_lock_shared(:namespace, :resource)");
    }

    public void exclusive(JdbcClient jdbc) {
        acquire(jdbc, "SELECT pg_advisory_xact_lock(:namespace, :resource)");
    }

    private void acquire(JdbcClient jdbc, String sql) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Transaction lock requires an active transaction");
        }
        jdbc.sql(sql).param("namespace", NAMESPACE).param("resource", resource)
                .query((rs, row) -> true).single();
    }
}
