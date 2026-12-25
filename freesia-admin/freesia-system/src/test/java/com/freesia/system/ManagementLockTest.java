package com.freesia.system;

import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.iam.api.AdministratorBootstrap;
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
                owner.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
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

    private void awaitBlockedBy(int owner, int count) {
        await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                AND :owner=ANY(pg_blocking_pids(pid))
                """).param("owner", owner).query(Integer.class).single() >= count);
    }
}
