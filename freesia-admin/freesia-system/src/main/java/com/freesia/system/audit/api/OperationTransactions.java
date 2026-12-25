package com.freesia.system.audit.api;

import com.freesia.common.error.ErrorCode;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** One invocation, one command ID. The caller writes its OK fact in the same transaction as the change. */
public interface OperationTransactions {
    /** A database receipt cannot restore a reservation released on unknown transaction completion. */
    interface RequiresConfirmedCommit {}

    default <T> T execute(TransactionTemplate transaction, String action, Function<UUID, T> work,
                          UnaryOperator<RuntimeException> onRollback) {
        return execute(transaction, action, work, onRollback, OperationError.UNCONFIRMED);
    }

    /** Preserve the caller's propagation and domain-specific error. Only a definite rollback invokes onRollback. */
    <T> T execute(TransactionTemplate transaction, String action, Function<UUID, T> work,
                  UnaryOperator<RuntimeException> onRollback, ErrorCode unconfirmed);
}
