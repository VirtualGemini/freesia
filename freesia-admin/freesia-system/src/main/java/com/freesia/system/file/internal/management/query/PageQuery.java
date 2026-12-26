package com.freesia.system.file.internal.management.query;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.dto.Page;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** Shared count and row predicate. Only fixed SQL fragments are supplied by the two file queries. */
public final class PageQuery {
    private final StringBuilder from;
    private final Map<String, Object> args = new HashMap<>();
    public PageQuery(String from) { this.from = new StringBuilder(from); }
    public void filter(String key, String sql, Object value) {
        if (value == null) return;
        where(sql, Map.of(key, value instanceof Instant instant ? Timestamp.from(instant) : value));
    }
    public void where(String sql, Map<String, ?> parameters) {
        from.append(" AND ").append(sql);
        args.putAll(parameters);
    }
    public JdbcClient.StatementSpec select(JdbcClient jdbc, String fields, String suffix) {
        return jdbc.sql(fields + from + suffix).params(args);
    }
    public <T> Page<T> fetch(JdbcClient jdbc, String fields, String order, Integer number, Integer limit, RowMapper<T> mapper) {
        return fetch(jdbc, fields, order, number, limit, "", mapper);
    }

    /** Optional outer query completes a limited page without widening the count or sort. */
    public <T> Page<T> fetch(JdbcClient jdbc, String fields, String order, Integer number, Integer limit,
                             String afterPage, RowMapper<T> mapper) {
        int page = number == null ? 1 : number, size = limit == null ? 20 : limit;
        if (size < 1 || size > 200 || page < 1) throw FileError.INVALID_INPUT.error();
        long total = select(jdbc, "SELECT count(*)", "").query(Long.class).single();
        var rows = select(jdbc, fields, " ORDER BY " + order + " LIMIT :limit OFFSET :offset" + afterPage)
                .param("limit", size).param("offset", (long) (page - 1) * size).query(mapper).list();
        return new Page<>(rows, total, page, size);
    }
}
