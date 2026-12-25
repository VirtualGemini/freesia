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

import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "freesia.audit.worker-delay=600000")
@DirtiesContext
class ArchiveCleanupTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired ArchiveWorker worker;
    @Autowired ArchiveQueries queries;
    @Autowired JdbcClient jdbc;

    @Test void failedDeletionDoesNotCompleteTheDay() {
        var day = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        jdbc.sql("""
                INSERT INTO freesia.sys_login_log(event_type,result,outcome_code,client_ip,event_time,created_at)
                VALUES ('LOGIN',1,'EXPIRED','127.0.0.1',now(),now()-interval '365 days')
                """).update();
        jdbc.sql("CREATE FUNCTION block_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture'; END; $$").update();
        jdbc.sql("CREATE TRIGGER block_cleanup BEFORE DELETE ON freesia.sys_login_log FOR EACH ROW EXECUTE FUNCTION block_cleanup()").update();
        try {
            worker.scheduled(day);
            assertThat(queries.policy(false).lastRun()).isNull();
        } finally {
            jdbc.sql("DROP FUNCTION block_cleanup() CASCADE").update();
        }
    }
}
