package com.freesia.system.notification.internal.record.query;

import com.freesia.common.error.ApiException;
import com.freesia.framework.data.cursor.Cursor;
import com.freesia.system.notification.api.MailAddressMask;
import com.freesia.system.notification.api.MailInputError;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailResult.Acceptance;
import com.freesia.system.notification.api.MailResult.Result;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.record.dto.MailRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Each API read is one PostgreSQL snapshot, including count, masked targets and the latest sender snapshot. */
@Component
public final class MailRecordQueries {
    private static final String COLUMNS = """
            m.id,m.purpose,m.language,m.created_at,m.finished_at,m.result,m.acceptance,m.record_confirmed,m.attempt_count,
            l.account_id,l.account_name,t.display_code,t.role,t.masked_address,t.result AS target_result
            """;
    private static final String JOINS = """
            LEFT JOIN LATERAL (SELECT a.account_id,a.account_name FROM freesia.mail_attempt a
                               WHERE a.message_id=m.id ORDER BY a.id DESC LIMIT 1) l ON true
            LEFT JOIN freesia.mail_target t ON t.message_id=m.id
            """;
    private static final String FIRST_PAGES = """
            LEFT JOIN (SELECT * FROM filtered ORDER BY created_at DESC,id DESC LIMIT :size OFFSET :offset) m ON true
            """;
    private static final String CONTINUE = """
            LEFT JOIN (SELECT * FROM filtered WHERE (created_at,id)<(:when,:atId)
                       ORDER BY created_at DESC,id DESC LIMIT :size) m ON true
            """;
    // Count logical messages, not targets or attempts. Select only IDs from the nearer
    // end of the filtered order before expanding the chosen messages into recipient rows.
    private static final String JUMP = """
            LEFT JOIN freesia.mail_message m ON m.id=ANY(CASE
                WHEN totals.total <= :offset THEN ARRAY[]::uuid[]
                WHEN :offset <= totals.total - :offset THEN
                    ARRAY(SELECT id FROM filtered ORDER BY created_at DESC,id DESC LIMIT :size OFFSET :offset)
                ELSE ARRAY(SELECT id FROM filtered ORDER BY created_at,id
                           LIMIT least(:size, totals.total - :offset)
                           OFFSET greatest(0, totals.total - :offset - :size))
            END)
            """;
    private final JdbcClient jdbc;
    public MailRecordQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    public MailRecord.Page page(int page, int size, Instant from, Instant to, MailPurpose purpose,
                                UUID accountId, Result result, String cursor) {
        if (page < 1 || size < 1 || size > 100 || (from != null && to != null && !from.isBefore(to))) {
            throw new ApiException(MailInputError.INVALID_INPUT);
        }
        var params = new HashMap<String,Object>();
        var where = new StringBuilder(" WHERE true");
        if (from != null) { where.append(" AND m.created_at>=:from"); params.put("from", Timestamp.from(from)); }
        if (to != null) { where.append(" AND m.created_at<:to"); params.put("to", Timestamp.from(to)); }
        if (purpose != null) { where.append(" AND m.purpose=:purpose"); params.put("purpose", purpose.name()); }
        if (result != null) { where.append(" AND m.result=:result"); params.put("result", result.name()); }
        if (accountId != null) {
            where.append(" AND EXISTS(SELECT 1 FROM freesia.mail_attempt a WHERE a.message_id=m.id AND a.account_id=:account)");
            params.put("account", accountId);
        }
        long offset = (long) (page - 1) * size;
        String messages;
        if (cursor == null) {
            messages = page <= 2 ? FIRST_PAGES : JUMP;
            params.put("size", size);
            params.put("offset", offset);
        } else {
            var seek = Cursor.decode(cursor);
            messages = CONTINUE;
            params.put("when", Timestamp.from(seek.time()));
            params.put("atId", seek.id());
            params.put("size", size + 1);
        }
        String sql = "WITH filtered AS NOT MATERIALIZED (SELECT m.* FROM freesia.mail_message m" + where + """
                ), totals AS (SELECT count(*) AS total FROM filtered)
                SELECT totals.total,
                """ + COLUMNS + " FROM totals " + messages + JOINS + " ORDER BY m.created_at DESC,m.id DESC,t.id";
        return jdbc.sql(sql).params(params).query(rs -> {
            long total = 0;
            var records = new LinkedHashMap<UUID, MailRecord>();
            while (rs.next()) {
                total = rs.getLong("total");
                UUID id = rs.getObject("id", UUID.class);
                if (id != null) addSummary(records, rs, id);
            }
            // Only a numbered page has a known rank. A cursor can outlive inserts or removals;
            // check for one extra distinct message, never one extra recipient.
            boolean more = cursor == null ? offset + size < total : records.size() > size;
            if (records.size() > size) records.pollLastEntry();
            String next = null;
            if (more) {
                var last = records.lastEntry().getValue();
                next = new Cursor(last.createdAt(), last.id()).encode();
            }
            return new MailRecord.Page(List.copyOf(records.values()), total, page, size, Math.ceilDiv(total, size), next);
        });
    }

    public MailRecord.Detail detail(UUID id) {
        String sql = "SELECT " + COLUMNS + """
                ,a.id AS aid,a.account_id AS a_account,a.account_name AS a_name,a.started_at AS a_start,
                a.finished_at AS a_end,a.result AS a_result,a.safe_reason,at.result AS a_target
                FROM freesia.mail_message m
                """ + JOINS + """
                LEFT JOIN freesia.mail_attempt a ON a.message_id=m.id
                LEFT JOIN freesia.mail_attempt_target at ON at.attempt_id=a.id AND at.target_id=t.id
                WHERE m.id=:id ORDER BY a.id,t.id
                """;
        return jdbc.sql(sql).param("id", id).query(rs -> {
            MailRecord summary = null;
            var seen = new HashSet<String>();
            var attempts = new LinkedHashMap<UUID, MailRecord.Attempt>();
            while (rs.next()) {
                if (summary == null) summary = summary(rs, id);
                if (rs.getString("display_code") != null && seen.add(rs.getString("display_code"))) {
                    summary.targets().add(target(rs, "target_result"));
                }
                UUID aid = rs.getObject("aid", UUID.class);
                if (aid == null) continue;
                var attempt = attempts.get(aid);
                if (attempt == null) {
                    attempt = new MailRecord.Attempt(rs.getObject("a_account", UUID.class), rs.getString("a_name"),
                            time(rs, "a_start"), time(rs, "a_end"), Result.valueOf(rs.getString("a_result")),
                            rs.getString("safe_reason"), new ArrayList<>());
                    attempts.put(aid, attempt);
                }
                if (rs.getString("a_target") != null) attempt.targets().add(target(rs, "a_target"));
            }
            if (summary == null) throw new ApiException(MailErrorCode.RECORD_MISSING);
            return new MailRecord.Detail(summary, List.copyOf(attempts.values()));
        });
    }

    private static void addSummary(Map<UUID, MailRecord> rows, ResultSet rs, UUID id) throws SQLException {
        var row = rows.get(id);
        if (row == null) { row = summary(rs, id); rows.put(id, row); }
        if (rs.getString("display_code") != null) row.targets().add(target(rs, "target_result"));
    }
    private static MailRecord summary(ResultSet rs, UUID id) throws SQLException {
        return new MailRecord(id, MailPurpose.valueOf(rs.getString("purpose")), rs.getString("language"),
                time(rs, "created_at"), time(rs, "finished_at"), Result.valueOf(rs.getString("result")),
                Acceptance.valueOf(rs.getString("acceptance")), rs.getBoolean("record_confirmed"),
                rs.getObject("attempt_count", Integer.class), rs.getObject("account_id", UUID.class),
                rs.getString("account_name"), new ArrayList<>());
    }
    private static MailRecord.Target target(ResultSet rs, String result) throws SQLException {
        // Older snapshots retain the same endpoints with an underscore between them.
        return new MailRecord.Target(rs.getString("display_code"), rs.getString("role"),
                MailAddressMask.format(rs.getString("masked_address")), rs.getString(result));
    }
    private static Instant time(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column); return t == null ? null : t.toInstant();
    }
}
