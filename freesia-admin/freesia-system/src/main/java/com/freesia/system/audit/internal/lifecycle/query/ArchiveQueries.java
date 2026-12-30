package com.freesia.system.audit.internal.lifecycle.query;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.*;
import com.freesia.system.audit.internal.management.dto.LogKind;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

@Component
public class ArchiveQueries {
    private final JdbcClient jdbc;
    private static final String JOB = """
            SELECT id,kind,start_at,end_at,config_id,config_name,actor_id,username,retry_actor,state,expected,processed,
                   size_bytes,created_at,started_at,retry_at,retry_count,finished_at,failure FROM freesia.sys_log_archive
            """;
    public ArchiveQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    public UUID allocate() { return jdbc.sql("SELECT uuidv7()").query(UUID.class).single(); }

    public LogPolicy policy(boolean lock) {
        return jdbc.sql("SELECT * FROM freesia.sys_log_policy WHERE scope_key='global'" + (lock ? " FOR UPDATE" : ""))
                .query(LogPolicy.class).single();
    }
    public ArchiveJob job(UUID id) {
        return jdbc.sql(JOB + " WHERE id=:id").param("id", id).query(ArchiveJob.class).optional()
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
    }
    public ArchivePage list(ArchiveFilter filter, List<String> kinds) {
        int page = Objects.requireNonNullElse(filter.current(), 1), size = Objects.requireNonNullElse(filter.size(), 20);
        if (page < 1 || size < 1 || size > 200) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        if (kinds.isEmpty()) return new ArchivePage(List.of(), 0, page, size);
        var params = new HashMap<String,Object>();
        params.put("kinds", kinds);
        String where = " WHERE kind IN (:kinds)";
        if (filter.id() != null && !filter.id().isBlank()) {
            where += " AND strpos(id::text,lower(:id))>0";
            params.put("id", filter.id().strip());
        }
        if (filter.kind() != null) { where += " AND kind=:kind"; params.put("kind", filter.kind()); }
        if (filter.mode() != null) where += switch (filter.mode()) {
            case "AUTO" -> " AND actor_id IS NULL";
            case "MANUAL" -> " AND actor_id IS NOT NULL";
            default -> throw new ApiException(CommonErrorCode.BAD_REQUEST);
        };
        if (filter.state() != null) { where += " AND state=:state"; params.put("state", filter.state()); }
        if (filter.start() != null) { where += " AND end_at>:start"; params.put("start", utc(filter.start())); }
        if (filter.end() != null) { where += " AND start_at<=:end"; params.put("end", utc(filter.end())); }
        if (filter.createdStart() != null) { where += " AND created_at>=:cs"; params.put("cs", utc(filter.createdStart())); }
        if (filter.createdEnd() != null) { where += " AND created_at<=:ce"; params.put("ce", utc(filter.createdEnd())); }
        long total = jdbc.sql("SELECT count(*) FROM freesia.sys_log_archive" + where).params(params).query(Long.class).single();
        var rows = jdbc.sql(JOB + where + " ORDER BY created_at DESC,id DESC LIMIT :limit OFFSET :skip")
                .params(params).param("limit", size).param("skip", (long) (page - 1) * size).query(ArchiveJob.class).list();
        return new ArchivePage(rows, total, page, size);
    }
    public List<ArchiveVolume> volumes(UUID job) {
        return jdbc.sql("SELECT * FROM freesia.sys_log_volume WHERE archive_id=:job ORDER BY part")
                .param("job", job).query(ArchiveVolume.class).list();
    }
    public ArchiveVolume volume(UUID object) {
        return jdbc.sql("SELECT * FROM freesia.sys_log_volume WHERE object_id=:object AND valid")
                .param("object", object).query(ArchiveVolume.class).optional().orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
    }
    public int coverage(UUID object) {
        return jdbc.sql("SELECT count(*) FROM freesia.sys_log_coverage WHERE object_id=:object")
                .param("object", object).query(Integer.class).single();
    }

    public long remaining(LogKind kind, Window window) {
        return pending(kind, window, "SELECT count(*) %s").query(Long.class).single();
    }

    public boolean hasRemaining(LogKind kind, Window window) {
        // Plan the anti-join for a fully covered window, but stop consuming it at the first uncovered row.
        return pending(kind, window, "WITH pending AS MATERIALIZED (SELECT 1 %s) SELECT EXISTS(SELECT FROM pending)")
                .query(Boolean.class).single();
    }

    private JdbcClient.StatementSpec pending(LogKind kind, Window window, String statement) {
        String from = "FROM " + kind.table + " l WHERE l.created_at>=:start AND l.created_at<:end"
                + " AND NOT EXISTS (SELECT 1 FROM freesia.sys_log_coverage c WHERE c.kind=:kind AND c.log_id=l.id)";
        return jdbc.sql(statement.formatted(from))
                .param("start", utc(window.start())).param("end", utc(window.end())).param("kind", kind.key);
    }

    public boolean active(LogKind kind, Window window) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT FROM freesia.sys_log_archive WHERE kind=:kind AND state IN ('QUEUED','RUNNING')
                    AND start_at<:end AND end_at>:start)
                """).param("kind", kind.key).param("start", utc(window.start())).param("end", utc(window.end()))
                .query(Boolean.class).single();
    }
    public Optional<ArchiveJob> failedAutomatic(LogKind kind, Instant end) {
        return jdbc.sql(JOB + """
                WHERE kind=:kind AND actor_id IS NULL AND state='FAILED' AND end_at<=:end
                AND EXISTS (SELECT FROM %s l WHERE l.created_at>=start_at AND l.created_at<end_at)
                ORDER BY created_at LIMIT 1
                """.formatted(kind.table)).param("kind", kind.key).param("end", utc(end)).query(ArchiveJob.class).optional();
    }
    public Optional<ArchiveJob> next() {
        return jdbc.sql(JOB + """
                WHERE state='QUEUED' OR (state='RUNNING' AND lease_until<now())
                ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query(ArchiveJob.class).optional();
    }
    public int nextPart(UUID job) {
        return jdbc.sql("SELECT coalesce(max(part),0)+1 FROM freesia.sys_log_volume WHERE archive_id=:job")
                .param("job", job).query(Integer.class).single();
    }
    public Optional<Instant> earliest(LogKind kind, Instant end) {
        return jdbc.sql("SELECT created_at FROM " + kind.table + " WHERE created_at<:end ORDER BY created_at,id LIMIT 1")
                .param("end", utc(end)).query((rs,n) -> rs.getTimestamp(1).toInstant()).optional();
    }
    // No broad delete: these exact IDs must still be eligible at commit, including coverage if required.
    public record Candidate(UUID id, UUID objectId) {}
    public List<Candidate> expired(LogKind kind, Instant end) {
        return jdbc.sql("SELECT l.id,c.object_id FROM " + kind.table + " l " + """
                LEFT JOIN freesia.sys_log_coverage c ON c.kind=:kind AND c.log_id=l.id
                WHERE l.created_at<:end ORDER BY l.created_at,l.id LIMIT 1000
                """).param("kind", kind.key).param("end", utc(end)).query(Candidate.class).list();
    }
    private static OffsetDateTime utc(Instant instant) { return instant.atOffset(ZoneOffset.UTC); }
}
