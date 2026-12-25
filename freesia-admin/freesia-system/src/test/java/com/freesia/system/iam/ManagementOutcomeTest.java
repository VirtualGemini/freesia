package com.freesia.system.iam;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.iam.api.AdministratorBootstrap;
import com.freesia.system.iam.api.IamErrorCode;
import com.freesia.system.iam.internal.role.dto.RoleInput;
import com.freesia.system.iam.internal.role.service.DeleteRoles;
import com.freesia.system.iam.internal.role.service.SaveRole;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(ManagementOutcomeTest.Fault.class)
@DirtiesContext
class ManagementOutcomeTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired JdbcClient jdbc;
    @Autowired SaveRole roles;
    @Autowired DeleteRoles deletion;
    @Autowired Fault fault;
    private UUID actor;

    @BeforeAll void initialize(@Autowired AdministratorBootstrap bootstrap) {
        actor = bootstrap.initialize("outcome-test", UUID.randomUUID().toString().toCharArray());
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(OperationAuditProbe.Configuration.class)
    static class Fault implements OperationAuditProbe {
        int injected;
        int targets;
        int batchInjected;
        int batchTargets;

        @Override public void beforeOperation(OperationAudit fact) {
            if (!fact.success()) return;
            if ("rollback".equals(fact.traceId()) && ++targets == 2) throw new IllegalStateException("second target");
            if ("committed".equals(fact.traceId())) OperationAuditProbe.failAfterCommit(() -> injected++);
            if ("committed-batch".equals(fact.traceId()) && ++batchTargets == 2)
                OperationAuditProbe.failAfterCommit(() -> batchInjected++);
        }
    }

    @Test void committedRoleReturnsItsIdAndADuplicateWithTheSameTraceIsStillRejected() {
        UUID id = create("COMMITTED", "committed");
        assertThat(fault.injected).isOne();
        assertThat(jdbc.sql("SELECT id FROM freesia.sys_role WHERE role_code='COMMITTED'")
                .query(UUID.class).list()).containsExactly(id);
        assertThat(outcomes("committed")).containsExactly("OK");
        assertThatThrownBy(() -> create("COMMITTED", "committed")).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.errorCode()).isEqualTo(IamErrorCode.ROLE_CODE_TAKEN));
        assertThat(outcomes("committed")).containsExactlyInAnyOrder("OK", "ROLE_CODE_TAKEN");
    }

    @Test void batchAuditsAndRoleChangesCommitOrRollBackTogether() {
        var ids = List.of(create("BATCH_A", "setup"), create("BATCH_B", "setup"));
        var token = deletion.preview(actor, ids).confirmationToken();
        assertThatThrownBy(() -> deletion.delete(actor, ids, token, "rollback")).hasMessage("second target");
        assertThat(outcomes("rollback")).containsExactly("INTERNAL_ERROR", "INTERNAL_ERROR");
        assertThat(deleted(ids)).isZero();
        var confirmed = deletion.preview(actor, ids).confirmationToken();
        assertThat(deletion.delete(actor, ids, confirmed, "committed-batch")).isTrue();
        assertThat(fault.batchInjected).isOne();
        assertThat(deleted(ids)).isEqualTo(2);
        assertThat(outcomes("committed-batch")).containsExactly("OK", "OK");
        assertThat(jdbc.sql("SELECT correlation_id FROM freesia.sys_operation_log WHERE trace_id='committed-batch'")
                .query(UUID.class).list()).doesNotContainNull().doesNotHaveDuplicates();
    }

    private UUID create(String code, String trace) {
        return roles.save(actor, null, new RoleInput(code, code, "", true), trace);
    }

    private int deleted(List<UUID> ids) {
        return jdbc.sql("SELECT count(*) FROM freesia.sys_role WHERE id IN (:ids) AND deleted")
                .param("ids", ids).query(Integer.class).single();
    }

    private List<String> outcomes(String trace) {
        return jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE trace_id=?")
                .param(trace).query(String.class).list();
    }
}
