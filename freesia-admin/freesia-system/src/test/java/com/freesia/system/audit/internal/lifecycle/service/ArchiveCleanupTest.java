package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.system.TestInfrastructure;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "freesia.audit.worker-delay=600000")
@DirtiesContext
class ArchiveCleanupTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired ArchiveWorker worker;
    @Autowired ArchiveQueries queries;
    @Autowired JdbcClient jdbc;

    @Test void pollingBacksOffUntilDeletionRecoversAndCompletesTheDayOnlyOnce() {
        var day = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        Instant start = ArchiveSchedule.scheduledAt(day);
        insertExpired();
        jdbc.sql("CREATE FUNCTION block_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture'; END; $$").update();
        jdbc.sql("CREATE TRIGGER block_cleanup BEFORE DELETE ON freesia.sys_login_log FOR EACH ROW EXECUTE FUNCTION block_cleanup()").update();
        try {
            worker.pollCleanup(start);
            worker.pollCleanup(start.plusSeconds(5));
            worker.pollCleanup(start.plusSeconds(59));
            assertThat(outcomes()).containsExactly("FAILED");
            worker.pollCleanup(start.plusSeconds(60));
            assertThat(outcomes()).containsExactly("FAILED", "FAILED");
            assertThat(queries.policy(false).lastRun()).isNull();
        } finally {
            jdbc.sql("DROP FUNCTION block_cleanup() CASCADE").update();
        }
        worker.pollCleanup(start.plusSeconds(179));
        assertThat(queries.policy(false).lastRun()).isNull();
        assertThat(expired()).isOne();
        worker.pollCleanup(start.plusSeconds(180));
        assertThat(queries.policy(false).lastRun()).isEqualTo(day);
        assertThat(expired()).isZero();
        assertThat(outcomes()).containsExactly("FAILED", "FAILED", "OK");

        // A late arrival is not a reason to run the completed day a second time.
        insertExpired();
        worker.pollCleanup(start.plusSeconds(300));
        assertThat(expired()).isOne();
    }

    private void insertExpired() {
        jdbc.sql("""
                INSERT INTO freesia.sys_login_log(event_type,result,outcome_code,client_ip,event_time,created_at)
                VALUES ('LOGIN',1,'EXPIRED','127.0.0.1',now(),now()-interval '365 days')
                """).update();
    }

    private int expired() {
        return jdbc.sql("SELECT count(*) FROM freesia.sys_login_log WHERE outcome_code='EXPIRED'").query(Integer.class).single();
    }

    private List<String> outcomes() {
        return jdbc.sql("""
                SELECT outcome_code FROM freesia.sys_operation_log WHERE action='system:log:login:cleanup' ORDER BY id
                """).query(String.class).list();
    }
}
