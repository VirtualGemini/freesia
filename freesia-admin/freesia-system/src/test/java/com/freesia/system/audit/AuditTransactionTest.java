package com.freesia.system.audit;

import com.freesia.common.audit.ClientOrigin;
import com.freesia.common.audit.LoginAudit;
import com.freesia.common.audit.OperationAudit;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.audit.api.LoginAudits;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.OperationReceipts;
import com.freesia.system.audit.api.OperationTransactions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext
class AuditTransactionTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired OperationAudits operations;
    @Autowired LoginAudits logins;
    @Autowired OperationReceipts receipts;
    @Autowired OperationTransactions commands;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcClient jdbc;

    @Test void onlyIndependentFactsSurviveAnOuterRollback() {
        String trace = UUID.randomUUID().toString();
        var success = new OperationAudit(null, "fixture:save", "item", null, true, "OK", trace, Instant.now());
        var denied = new OperationAudit(null, "fixture:save", "item", null, false, "DENIED", trace, Instant.now());
        var origin = new ClientOrigin("127.0.0.1", trace, null, ClientOrigin.Location.unknown());
        var result = delivery(UUID.randomUUID(), "NOT_ATTEMPTED");
        assertThatThrownBy(() -> operations.inTransaction(success)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> operations.inTransaction(result)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> operations.failureIndependently(success)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> operations.failureIndependently(result)).isInstanceOf(IllegalArgumentException.class);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            operations.inTransaction(success);
            operations.inTransaction(result);
            operations.failureIndependently(denied);
            logins.recordIndependently(new LoginAudit(null, null, null, "LOGIN", false, "INVALID_CREDENTIALS", origin, Instant.now()));
            assertThat(outcomes(trace)).containsExactlyInAnyOrder("OK", "DENIED");
            assertThat(receipts.confirms(result.correlationId(), result.action(), result.outcomeCode())).isTrue();
            status.setRollbackOnly();
        });
        assertThat(outcomes(trace)).containsExactly("DENIED");
        assertThat(receipts.confirms(result.correlationId(), result.action(), result.outcomeCode())).isFalse();
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_login_log WHERE trace_id=?")
                .param(trace).query(String.class).list()).containsExactly("INVALID_CREDENTIALS");
    }

    @Test void participatingCommandNeverConfirmsItsOwnUncommittedReceipt() {
        var tx = new TransactionTemplate(transactions);
        var trace = UUID.randomUUID().toString();
        var failure = new IllegalStateException("outer transaction still active");
        tx.executeWithoutResult(status -> {
            assertThatThrownBy(() -> commands.execute(tx, "fixture:save", id -> {
                operations.inTransaction(new OperationAudit(null, "fixture:save", "item", null,
                        true, "OK", trace, Instant.now(), id, null));
                throw failure;
            }, rejected -> { throw new AssertionError(rejected); })).isSameAs(failure);
            status.setRollbackOnly();
        });
        assertThat(outcomes(trace)).isEmpty();
    }

    @Test void duplicateDeliveryFactsRequireTheSameOutcome() {
        var id = UUID.randomUUID();
        var tx = new TransactionTemplate(transactions);
        var result = delivery(id, "NOT_ATTEMPTED");
        tx.executeWithoutResult(status -> operations.inTransaction(result));
        tx.executeWithoutResult(status -> operations.inTransaction(result));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> operations.inTransaction(delivery(id, "INTERRUPTED"))))
                .isInstanceOf(DataRetrievalFailureException.class);
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE correlation_id=?")
                .param(id).query(String.class).list()).containsExactly("NOT_ATTEMPTED");
    }

    private OperationAudit delivery(UUID id, String outcome) {
        return new OperationAudit(null, "mail:test:result", "MAIL_MESSAGE", id.toString(), false, outcome,
                null, Instant.now(), id, null);
    }

    private java.util.List<String> outcomes(String trace) {
        return jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE trace_id=?")
                .param(trace).query(String.class).list();
    }
}
