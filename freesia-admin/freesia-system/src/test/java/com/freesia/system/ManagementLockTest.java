package com.freesia.system;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.iam.api.AdministratorBootstrap;
import com.freesia.system.iam.internal.role.dto.RoleInput;
import com.freesia.system.iam.internal.role.service.DeleteRoles;
import com.freesia.system.iam.internal.role.service.SaveRole;
import com.freesia.system.iam.internal.verification.service.AccessPolicy;
import com.freesia.system.notification.internal.management.service.MailManagement;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
class ManagementLockTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired JdbcClient jdbc;
    @Autowired FileActions files;
    @Autowired MailManagement mail;
    @Autowired AccessPolicy policy;
    @Autowired SaveRole roles;
    @Autowired DeleteRoles deletion;
    @Autowired GlobalResourceAccess grants;
    @Autowired PlatformTransactionManager transactions;
    private UUID actor;

    @BeforeAll void initialize(@Autowired AdministratorBootstrap bootstrap) {
        actor = bootstrap.initialize("lock-test", UUID.randomUUID().toString().toCharArray());
    }

    @Test void grantLocksRejectAutocommit() {
        assertThatThrownBy(grants::stabilizeGrants).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(grants::lockGrantChanges).isInstanceOf(IllegalStateException.class);
    }

    @Test void fileWriteExcludesOtherFileWorkAndRevocationButNotMailConfiguration() throws Exception {
        var owner = new CompletableFuture<Integer>();
        var release = new CompletableFuture<Boolean>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var held = pool.submit(() -> files.change(actor, "system:file-config:update", UUID.randomUUID(), () -> {
                files.shared(actor, "system:file-config:update");
                owner.complete(backendPid());
                return release.orTimeout(20, TimeUnit.SECONDS).join();
            }));
            try {
                int pid = owner.get(5, TimeUnit.SECONDS);
                var inspection = pool.submit(() -> files.inspect(() -> true));
                awaitBlockedBy(pid, 1);
                var independent = pool.submit(() -> mail.write(actor, "system:mail-group:create", "MAIL_GROUP",
                        null, null, UUID::randomUUID));
                assertThat(independent.get(5, TimeUnit.SECONDS)).isNotNull();
                var revocation = pool.submit(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> grants.lockGrantChanges()));
                awaitBlockedBy(pid, 2);
                release.complete(true);
                assertThat(inspection.get(5, TimeUnit.SECONDS)).isTrue();
                revocation.get(5, TimeUnit.SECONDS);
            } finally { release.complete(true); }
            assertThat(held.get(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void accessReadCompletesWhileFileInspectionIsStillOpen() {
        var expected = policy.publicAccess();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var duringInspection = files.inspect(() -> CompletableFuture.supplyAsync(() -> policy.configured(actor), pool)
                    .orTimeout(5, TimeUnit.SECONDS).join());
            assertThat(duringInspection).isEqualTo(expected);
        }
    }

    @Test void accessReadWaitsForRevocationAndChecksTheCommittedGrant() {
        assertThat(policy.configured(actor)).isNotNull();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var read = new TransactionTemplate(transactions).execute(status -> {
                grants.lockGrantChanges();
                assertThat(jdbc.sql("""
                        DELETE FROM freesia.sys_role_menu_permission
                        WHERE role_id=(SELECT id FROM freesia.sys_role WHERE role_code='R_SUPER')
                        AND menu_id=(SELECT id FROM freesia.sys_menu WHERE auth_mark=:permission)
                        """).param("permission", AccessPolicy.READ).update()).isOne();
                var pending = pool.submit(() -> policy.configured(actor));
                awaitBlockedBy(backendPid(), 1);
                return pending;
            });
            assertThatThrownBy(() -> read.get(5, TimeUnit.SECONDS)).cause().isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(CommonErrorCode.FORBIDDEN));
        } finally {
            jdbc.sql("""
                    INSERT INTO freesia.sys_role_menu_permission(role_id,menu_id)
                    SELECT r.id,m.id FROM freesia.sys_role r CROSS JOIN freesia.sys_menu m
                    WHERE r.role_code='R_SUPER' AND m.auth_mark=:permission ON CONFLICT DO NOTHING
                    """).param("permission", AccessPolicy.READ).update();
        }
    }

    @Test void accessReadHoldsGrantsThroughCommitAgainstChangesAndSensitivePreviews() throws Exception {
        UUID role = roles.save(actor, null, new RoleInput("PREVIEW", "Preview", "", true), "setup");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = new TransactionTemplate(transactions).execute(status -> {
                var settings = policy.configured(actor);
                int pid = backendPid();
                var change = pool.submit(() -> policy.change(actor, AccessPolicy.EMAIL,
                        settings.emailLoginEnabled(), "change"));
                var preview = pool.submit(() -> deletion.preview(actor, List.of(role)).confirmationToken() != null);
                awaitBlockedBy(pid, 2);
                return List.of(change, preview);
            });
            for (var task : pending) assertThat(task.get(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private int backendPid() {
        return jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
    }

    private void awaitBlockedBy(int owner, int count) {
        await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                AND :owner=ANY(pg_blocking_pids(pid))
                """).param("owner", owner).query(Integer.class).single() >= count);
    }
}
