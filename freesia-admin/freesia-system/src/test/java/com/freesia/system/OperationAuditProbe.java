package com.freesia.system;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationContext;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

/** Test-only barriers and fault injection around the real synchronous audit writer. */
public interface OperationAuditProbe {
    void beforeOperation(OperationAudit fact) throws InterruptedException;

    static void failAfterCommit(Runnable injected) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                injected.run();
                throw new IllegalStateException("Fixture lost commit acknowledgement");
            }
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    class Configuration {
        @Bean @Primary
        OperationAudits guardedOperations(@Qualifier("recordOperationAudit") OperationAudits delegate,
                                          List<OperationAuditProbe> probes) {
            return new OperationAudits() {
                private void check(OperationAudit fact) {
                    try {
                        for (var probe : probes) probe.beforeOperation(fact);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }

                @Override public void inTransaction(OperationAudit fact) {
                    check(fact);
                    delegate.inTransaction(fact);
                }

                @Override public void inTransaction(OperationAudit fact, OperationContext context) {
                    check(fact);
                    delegate.inTransaction(fact, context);
                }

                @Override public void failureIndependently(OperationAudit rejection) {
                    check(rejection);
                    delegate.failureIndependently(rejection);
                }
            };
        }
    }
}
