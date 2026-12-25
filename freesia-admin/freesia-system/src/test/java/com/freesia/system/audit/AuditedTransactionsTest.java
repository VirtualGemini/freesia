package com.freesia.system.audit;

import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.OperationError;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.audit.api.OperationTransactions;
import com.freesia.system.audit.internal.operation.service.AuditedTransactions;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AuditedTransactionsTest {
    private final OperationReceipts receipts = mock(OperationReceipts.class);
    private final OperationTransactions commands = new AuditedTransactions(receipts);
    private final TransactionTemplate uncertain = new TransactionTemplate(new AbstractPlatformTransactionManager() {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object tx, TransactionDefinition definition) {}
        @Override protected void doCommit(DefaultTransactionStatus status) { throw new TransactionSystemException("lost ack"); }
        @Override protected void doRollback(DefaultTransactionStatus status) { throw new AssertionError(); }
    });

    @Test void lostAcknowledgementRecoversEvenANullResultWithoutReplay() {
        var written = new AtomicReference<UUID>();
        when(receipts.confirms(any(), eq("save"), eq("OK"))).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return written.get().equals(call.getArgument(0));
        });
        Object result = commands.execute(uncertain, "save", id -> {
            assertThat(written.compareAndSet(null, id)).isTrue();
            return null;
        }, this::unexpectedRollback);
        assertThat(result).isNull();
        verify(receipts).confirms(written.get(), "save", "OK");
    }

    @Test void missingAndUnavailableReceiptsNeitherConfirmNorReject() {
        when(receipts.confirms(any(), eq("save"), eq("OK"))).thenReturn(false).thenThrow(new IllegalStateException());
        var calls = new AtomicInteger();
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> commands.execute(uncertain, "save", id -> calls.incrementAndGet(), this::unexpectedRollback))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.errorCode()).isEqualTo(OperationError.UNCONFIRMED));
        }
        assertThat(calls.get()).isEqualTo(2);
        verify(receipts, times(2)).confirms(any(), eq("save"), eq("OK"));
    }

    @Test void aDatabaseReceiptCannotRestoreAReleasedReservation() {
        record Reservation() implements OperationTransactions.RequiresConfirmedCommit {}
        assertThatThrownBy(() -> commands.execute(uncertain, "issue", id -> new Reservation(), this::unexpectedRollback))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.errorCode()).isEqualTo(OperationError.UNCONFIRMED));
        verifyNoInteractions(receipts);
    }

    private RuntimeException unexpectedRollback(RuntimeException failure) { throw new AssertionError(failure); }
}
