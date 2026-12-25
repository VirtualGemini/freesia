package com.freesia.system.file;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.internal.operation.service.AuditedTransactions;
import com.freesia.system.file.api.AvatarFiles;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.management.service.FileLocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import static org.assertj.core.api.Assertions.assertThat;

class FileOutcomeTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aLostCommitAcknowledgementDoesNotReplayTheBinding(boolean confirmed) {
        var grants = new GlobalResourceAccess() {
            public void requirePermission(UUID account, String permission) { throw new AssertionError(); }
            public void stabilizeGrants() {}
            public void lockGrantChanges() { throw new AssertionError(); }
        };
        var manager = new AbstractPlatformTransactionManager() {
            protected Object doGetTransaction() { return new Object(); }
            protected void doBegin(Object tx, TransactionDefinition definition) {}
            protected void doCommit(DefaultTransactionStatus status) { throw new TransactionSystemException("lost ack"); }
            protected void doRollback(DefaultTransactionStatus status) { throw new AssertionError(); }
        };
        var checks = new AtomicInteger();
        var operations = mock(OperationAudits.class);
        var commands = new AuditedTransactions((receipt, action, outcome) -> {
            verify(operations).inTransaction(argThat(fact -> receipt.equals(fact.correlationId())
                    && action.equals(fact.action()) && outcome.equals(fact.outcomeCode())));
            checks.incrementAndGet();
            return confirmed;
        });
        var actions = new FileActions(null, grants, manager, operations, commands, null, null, mock(FileLocks.class));
        var calls = new AtomicInteger();
        AvatarFiles.Binding binding = file -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            calls.incrementAndGet();
        };
        var id = UUID.randomUUID();
        Supplier<UUID> save = () -> actions.change(UUID.randomUUID(), "account:avatar:save", id, () -> {
            binding.bind(id);
            return id;
        });
        if (confirmed) assertThat(save.get()).isEqualTo(id);
        else assertThat(FileError.unconfirmed(assertThrows(ApiException.class, save::get))).isTrue();
        verify(operations, never()).failureIndependently(any());
        assertThat(calls.get()).isOne();
        assertThat(checks.get()).isOne();
    }

    @Test
    void onlyAnUnconfirmedCommitPreventsCompensationNotEveryUnavailableResponse() {
        var failure = FileError.UNCERTAIN.error();
        assertThat(FileError.unconfirmed(failure)).isTrue();
        assertThat(failure.errorCode().code()).isEqualTo(13008);
        assertThat(failure.errorCode().httpStatus()).isEqualTo(503);
        assertThat(failure.errorCode().i18nKey()).isEqualTo("file.error.uncertain");
        assertThat(OperationAudit.failure(failure)).isEqualTo("FILE_UNCERTAIN");
        assertThat(FileError.unconfirmed(FileError.NO_TARGET.error())).isFalse();
        assertThat(FileError.unconfirmed(new IllegalStateException())).isFalse();
    }
}
