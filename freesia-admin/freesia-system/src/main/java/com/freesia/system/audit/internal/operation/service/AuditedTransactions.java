package com.freesia.system.audit.internal.operation.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.ErrorCode;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.audit.api.OperationTransactions;
import org.springframework.stereotype.Component;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;

@Component
public final class AuditedTransactions implements OperationTransactions {
    private final OperationReceipts receipts;

    public AuditedTransactions(OperationReceipts receipts) { this.receipts = receipts; }

    @Override
    public <T> T execute(TransactionTemplate transaction, String action, Function<UUID, T> work,
                         UnaryOperator<RuntimeException> onRollback, ErrorCode unconfirmed) {
        var attempt = new Attempt<T>();
        T result;
        try {
            result = transaction.execute(status -> {
                // A participating transaction cannot determine its owner's outcome or read its own receipt as proof.
                attempt.joined = !status.isNewTransaction();
                if (!attempt.joined) TransactionSynchronizationManager.registerSynchronization(attempt);
                attempt.value = work.apply(attempt.command);
                attempt.finished = true; // null is a valid result
                return attempt.value;
            });
        } catch (RuntimeException failure) {
            if (attempt.joined) throw failure;
            if (attempt.state == TransactionSynchronization.STATUS_ROLLED_BACK) throw onRollback.apply(failure);
            if (!attempt.finished) throw new ApiException(unconfirmed);
            if (attempt.state == TransactionSynchronization.STATUS_COMMITTED) return attempt.value;
            if (!(attempt.value instanceof RequiresConfirmedCommit) && confirmed(attempt.command, action)) return attempt.value;
            throw new ApiException(unconfirmed);
        }
        // An explicit local rollback-only flag can end execute normally without committing.
        if (attempt.state == TransactionSynchronization.STATUS_ROLLED_BACK) {
            throw onRollback.apply(new UnexpectedRollbackException("Command rolled back"));
        }
        return result;
    }

    private boolean confirmed(UUID command, String action) {
        try { return receipts.confirms(command, action, "OK"); }
        catch (RuntimeException unavailable) { return false; }
    }

    private static final class Attempt<T> implements TransactionSynchronization {
        private final UUID command = UUID.randomUUID();
        private int state = STATUS_UNKNOWN;
        private boolean joined;
        private boolean finished;
        private T value;

        @Override public void afterCompletion(int status) { state = status; }
    }
}
