package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.Window;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.query.LogQueries;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "freesia.audit.worker-delay=600000")
@DirtiesContext
class ArchiveVolumeTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired ArchiveWorker worker;
    @Autowired ArchiveQueries queries;
    @Autowired LogQueries logs;
    @Autowired JdbcClient jdbc;
    private final LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(1);
    private UUID job;

    @BeforeEach void enqueue() {
        jdbc.sql("""
                TRUNCATE freesia.sys_operation_log, freesia.sys_log_coverage, freesia.sys_log_volume,
                    freesia.sys_log_archive, freesia.sys_login_log, freesia.sys_api_log
                """).update();
        jdbc.sql("""
                UPDATE freesia.sys_log_policy SET auto_archive=true, last_run=NULL,
                    config_id=(SELECT id FROM freesia.sys_file_config WHERE storage=1)
                """).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_login_log(event_type,result,outcome_code,client_ip,event_time,created_at)
                VALUES ('LOGIN',1,'EXPIRED','127.0.0.1',now(),now()-interval '365 days')
                """).update();
        worker.scheduled(day);
        job = jdbc.sql("SELECT id FROM freesia.sys_log_archive WHERE state='QUEUED'").query(UUID.class).single();
    }

    @Test void pendingCheckMatchesExactCountsByKindAndHalfOpenIngestionWindow() {
        worker.runNext();
        var object = queries.volumes(job).getFirst().objectId();
        var start = day.atStartOfDay().atOffset(ZoneOffset.UTC);
        var window = new Window(start.toInstant(), start.plusSeconds(1).toInstant());
        insertLogs(start.minusNanos(1000));
        insertLogs(start.plusSeconds(1));
        for (var kind : LogKind.values()) assertPending(kind, window, 0);

        // The same UUID may appear in all three tables. Coverage only applies to its own kind.
        var first = insertLogs(start);
        var last = insertLogs(start.plusNanos(999_999_000));
        for (var kind : LogKind.values()) {
            assertPending(kind, window, 2);
            String cover = "INSERT INTO freesia.sys_log_coverage(kind,log_id,object_id) VALUES (?,?,?)";
            jdbc.sql(cover).params(kind.key, first, object).update();
            assertPending(kind, window, 1);
            jdbc.sql(cover).params(kind.key, last, object).update();
            assertPending(kind, window, 0);
        }
    }

    private void assertPending(LogKind kind, Window window, long expected) {
        assertThat(queries.remaining(kind, window)).as("count for %s", kind).isEqualTo(expected);
        assertThat(queries.hasRemaining(kind, window)).as("pending for %s", kind).isEqualTo(expected > 0);
    }

    private UUID insertLogs(OffsetDateTime createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO freesia.sys_login_log(id,created_at,event_type,result,outcome_code,client_ip,event_time)
                VALUES (?,?,'LOGIN',1,'OK','127.0.0.1',now())
                """).params(id, createdAt).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_operation_log(id,created_at,action,result,outcome_code,occurred_at)
                VALUES (?,?,'system:log:login:query',1,'OK',now())
                """).params(id, createdAt).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_api_log(id,created_at,client_ip,request_method,request_uri,http_status,result,cost_time_ms,api_time)
                VALUES (?,?,'127.0.0.1','GET','/api/account/info',200,1,0,now())
                """).params(id, createdAt).update();
        return id;
    }

    @Test void operationExportsNeverIncludeOnlineContext() {
        var start = java.time.Instant.now().minusSeconds(300);
        var rows = logs.archive(LogKind.OPERATION, start, start.plusSeconds(600), null, 100);
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().operationContext()).isNull();
        assertThat(jdbc.sql("SELECT operation_context->>'mode' FROM freesia.sys_operation_log").query(String.class).single())
                .isEqualTo("AUTO");
    }

    private java.util.List<String> events() {
        return jdbc.sql("""
                SELECT split_part(action, ':', -1) || ':' || outcome_code FROM freesia.sys_operation_log
                WHERE target_id=? AND target_type='LOG_ARCHIVE' AND actor_id IS NULL
                    AND creator_name='System' AND creator_id IS NULL ORDER BY id
                """).param(job.toString()).query(String.class).list();
    }

    @Test void suppressedFailureFactRollsBackTheFailedStateUntilTheLeaseCanBeRecovered() {
        suppress("INSERT ON freesia.sys_operation_log FOR EACH ROW", () ->
                assertThatThrownBy(worker::runNext).isInstanceOf(RuntimeException.class));
        assertThat(queries.job(job).state()).isEqualTo("RUNNING");
        var firstStart = queries.job(job).startedAt();
        assertThat(firstStart).isNotNull();
        assertThat(events()).containsExactly("archive-auto:OK");
        jdbc.sql("UPDATE freesia.sys_log_archive SET lease_until=now()-interval '1 minute'").update();
        worker.runNext();
        assertThat(queries.job(job).state()).isEqualTo("DONE");
        assertThat(events()).containsExactly("archive-auto:OK", "archive-complete:OK");
        assertThat(queries.job(job).startedAt()).isAfter(firstStart);
        assertThat(queries.job(job).retryCount()).isZero();
        assertThat(queries.job(job).retryAt()).isNull();
        assertOnline(1);
    }

    @Test void automaticSubmissionAndItsReceiptAreAtomic() {
        jdbc.sql("DELETE FROM freesia.sys_log_archive").update();
        suppress("INSERT ON freesia.sys_operation_log FOR EACH ROW WHEN (NEW.action='system:log:login:archive-auto' AND NEW.result=1)",
                () -> worker.scheduled(day));
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_log_archive").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT result FROM freesia.sys_operation_log WHERE action='system:log:login:archive-auto' ORDER BY id")
                .query(Integer.class).list()).containsExactly(1, 0);
        assertThat(queries.policy(false).lastRun()).isNull();
    }

    @Test void pendingArchivesPollNormallyButMissingCompletionBacksOffWithoutRepeatingCleanup() {
        var start = ArchiveSchedule.scheduledAt(day);
        worker.pollCleanup(start);
        assertThat(queries.policy(false).lastRun()).isNull();
        worker.runNext();
        suppress("UPDATE OF last_run ON freesia.sys_log_policy FOR EACH ROW", () ->
                assertThatThrownBy(() -> worker.pollCleanup(start.plusSeconds(5))).isInstanceOf(ApiException.class));
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_login_log").query(Integer.class).single()).isZero();
        worker.pollCleanup(start.plusSeconds(10));
        assertThat(queries.policy(false).lastRun()).isNull();
        worker.pollCleanup(start.plusSeconds(65));
        assertThat(queries.policy(false).lastRun()).isEqualTo(day);
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE action='system:log:login:cleanup'")
                .query(String.class).list()).containsExactly("OK");
    }

    @Test void missingVolumeRegistrationRollsBackProgressAndDiscardsTheUpload() {
        suppress("INSERT ON freesia.sys_log_volume FOR EACH ROW", worker::runNext);
        assertThat(queries.job(job).state()).isEqualTo("FAILED");
        assertThat(queries.job(job).processed()).isZero();
        assertThat(queries.volumes(job)).isEmpty();
        assertThat(jdbc.sql("SELECT state FROM freesia.sys_file_object WHERE purpose='ARCHIVE' ORDER BY id DESC LIMIT 1")
                .query(String.class).single()).isEqualTo("DELETED");
        assertOnline(0);
    }

    @Test void suppressedCompletionDoesNotLeaveAnOwnedJobRunningOrAuditItAsDone() {
        suppress("UPDATE OF state ON freesia.sys_log_archive FOR EACH ROW WHEN (NEW.state='DONE')", worker::runNext);
        assertThat(queries.job(job).state()).isEqualTo("FAILED");
        assertThat(events()).containsExactly("archive-auto:OK", "archive-failed:ARCHIVE_WRITE");
        assertOnline(1);
    }

    @Test void failedAutomaticArchiveDoesNotCompleteCleanupOrRetryBeforeTheNextCutoff() {
        suppress("INSERT ON freesia.sys_log_volume FOR EACH ROW", worker::runNext);
        worker.scheduled(day);
        assertThat(queries.job(job).state()).isEqualTo("FAILED");
        assertThat(queries.policy(false).lastRun()).isNull();
        // Move the failure to the preceding schedule day to exercise the normal automatic retry.
        var firstStart = queries.job(job).startedAt();
        jdbc.sql("UPDATE freesia.sys_log_archive SET finished_at=now()-interval '3 days'").update();
        suppress("UPDATE ON freesia.sys_log_archive FOR EACH ROW", () -> worker.scheduled(day));
        assertThat(queries.job(job).retryCount()).isZero();
        assertThat(queries.job(job).retryAt()).isNull();
        assertThat(queries.job(job).state()).isEqualTo("FAILED");
        assertThat(queries.policy(false).lastRun()).isNull();
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE action='system:log:login:cleanup'")
                .query(String.class).list()).containsExactly("FAILED");
        worker.scheduled(day);
        assertThat(queries.job(job).state()).isEqualTo("QUEUED");
        var queued = queries.job(job);
        assertThat(queued.retryCount()).isOne();
        assertThat(queued.retryAt()).isAfter(firstStart);
        assertThat(queued.startedAt()).isEqualTo(firstStart);
        worker.runNext();
        worker.scheduled(day);
        assertThat(queries.job(job).startedAt()).isAfter(queued.retryAt());
        assertThat(queries.job(job).state()).isEqualTo("DONE");
        assertThat(events()).containsExactly("archive-auto:OK", "archive-failed:ARCHIVE_WRITE",
                "archive-retry:ARCHIVE_BUSY", "archive-retry:OK", "archive-complete:OK");
        assertThat(jdbc.sql("""
                SELECT coalesce(operation_context->>'mode' || ':' || (operation_context->>'processedRecords')
                    || ':' || coalesce(operation_context->>'failureReason','-'), 'rejected')
                FROM freesia.sys_operation_log WHERE target_id=? ORDER BY id
                """).param(job.toString()).query(String.class).list())
                .containsExactly("AUTO:0:-", "AUTO:0:WRITE", "rejected", "AUTO:0:-", "AUTO:1:-");
        assertThat(queries.policy(false).lastRun()).isEqualTo(day);
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_login_log").query(Integer.class).single()).isZero();
    }

    @Test void damagedVolumeAndCoverageAreInvalidatedTogether() {
        worker.runNext();
        var object = queries.volumes(job).getFirst().objectId();
        jdbc.sql("UPDATE freesia.sys_file_content SET content=set_byte(content,0,0) WHERE object_id=?").param(object).update();
        for (var write : new String[]{"DELETE ON freesia.sys_log_coverage FOR EACH ROW", "UPDATE ON freesia.sys_log_archive FOR EACH ROW",
                "INSERT ON freesia.sys_operation_log FOR EACH ROW WHEN (NEW.action='system:log:login:archive-damaged')"}) {
            suppress(write, () -> worker.scheduled(day));
            assertThat(queries.job(job).state()).isEqualTo("DONE");
            assertThat(queries.volume(object).valid()).isTrue();
            assertOnline(1);
        }
        worker.scheduled(day);
        assertThat(queries.job(job).state()).isEqualTo("FAILED");
        assertThat(queries.job(job).processed()).isZero();
        assertThat(events()).containsExactly("archive-auto:OK", "archive-complete:OK", "archive-damaged:ARCHIVE_INTEGRITY");
        assertThat(jdbc.sql("""
                SELECT operation_context @> '{"part":1,"records":1,"processedRecords":0,"failureReason":"CORRUPT"}'::jsonb
                FROM freesia.sys_operation_log WHERE target_id=? AND action='system:log:login:archive-damaged'
                """).param(job.toString()).query(Boolean.class).single()).isTrue();
        assertOnline(0);
    }

    @Test void missingCoverageDeletionRollsBackExpirationAndItsSuccessAudit() {
        worker.runNext();
        suppress("DELETE ON freesia.sys_log_coverage FOR EACH ROW", () -> worker.scheduled(day));
        assertOnline(1);
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE action='system:log:login:cleanup'")
                .query(String.class).list()).containsExactly("FAILED");
        worker.scheduled(day);
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_login_log").query(Integer.class).single()).isZero();
    }

    private void assertOnline(int covered) {
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_login_log").query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_log_coverage").query(Integer.class).single()).isEqualTo(covered);
    }

    private void suppress(String write, Runnable operation) {
        jdbc.sql("CREATE FUNCTION suppress_write() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END; $$").update();
        try {
            jdbc.sql("CREATE TRIGGER suppress_write BEFORE " + write + " EXECUTE FUNCTION suppress_write()").update();
            operation.run();
        } finally {
            jdbc.sql("DROP FUNCTION suppress_write() CASCADE").update();
        }
    }
}
