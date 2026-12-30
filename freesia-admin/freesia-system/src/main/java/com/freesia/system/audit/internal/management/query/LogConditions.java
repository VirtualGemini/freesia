package com.freesia.system.audit.internal.management.query;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.data.cursor.Cursor;
import com.freesia.framework.security.DataRange;
import com.freesia.system.audit.internal.management.dto.LogKind;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Same predicate for counts, pages, details, candidates and targets. No client SQL fragments. */
final class LogConditions {
    static final String MODULE = "split_part(action, ':', 2)";
    // Older workers targeted the source log and downloads appended a part number.
    // Use the same compatibility projection in predicates and results, never in the archive payload.
    static final String TARGET_TYPE = """
            CASE WHEN action ~ '^system:log:(login|operation|api):archive-(complete|failed)$'
                      AND target_type IN ('LOGIN_LOG','OPERATION_LOG','API_LOG') THEN 'LOG_ARCHIVE'
                 ELSE upper(replace(target_type, '-', '_')) END""";
    static final String TARGET_ID = """
            CASE WHEN action='system:log:archive:download' AND target_type='LOG_ARCHIVE'
                      AND target_id ~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}:[0-9]+$' THEN split_part(target_id, ':', 1)
                 ELSE target_id END""";
    static final String SYSTEM_ACTOR = """
            actor_id IS NULL AND username IS NULL AND creator_id IS NULL AND creator_name='System'
            AND action ~ '^system:log:(login|operation|api):(archive-(auto|retry|complete|failed|damaged)|cleanup)$'""";
    static final String TYPE = """
            CASE WHEN split_part(action, ':', -1) IN ('query','detail','observations') THEN 'QUERY'
                 WHEN split_part(action, ':', -1) IN ('create','upload') THEN 'CREATE'
                 WHEN split_part(action, ':', -1) IN ('delete','delete-batch') THEN 'DELETE'
                 WHEN split_part(action, ':', -1) IN ('clean','cleanup') THEN 'CLEAN'
                 WHEN split_part(action, ':', -1) IN ('retry','archive-retry') THEN 'RETRY'
                 WHEN split_part(action, ':', -1)='download' THEN 'DOWNLOAD'
                 WHEN split_part(action, ':', -1) IN ('archive','archive-auto','archive-complete','archive-failed','archive-damaged') THEN 'ARCHIVE'
                 WHEN split_part(action, ':', -1) LIKE 'force%' THEN 'FORCE'
                 WHEN split_part(action, ':', -1) IN ('update','save','enable','disable','transfer','status','permission')
                      THEN 'UPDATE' ELSE 'OTHER' END""";
    private static final Set<String> EXACT_SEARCH = Set.of("traceId", "sessionId", "result", "httpStatus", "businessCode");
    private final LogKind kind;
    private boolean textSearch;
    private final StringBuilder where = new StringBuilder(" WHERE true");
    private final Map<String, Object> parameters = new HashMap<>();

    LogConditions(LogKind kind, DataRange scope) {
        this.kind = kind;
        where.append(" AND ").append(scope.predicate(kind.owner, "organization_id", parameters));
    }

    LogConditions exact(String column, String name, Object value) {
        if (value != null) {
            where.append(" AND ").append(column).append("=:").append(name);
            parameters.put(name, value);
        }
        return this;
    }

    private void outcome(String value) {
        if (value == null) return;
        where.append(" AND outcome_code IN (:outcomes)");
        parameters.put("outcomes", LogCodes.aliases(value));
    }

    private void contains(String column, String name, String value) {
        if (value != null) {
            textSearch = true;
            where.append(" AND strpos(lower(").append(column).append("),lower(:").append(name).append(")) > 0");
            parameters.put(name, value);
        }
    }

    private void interval(String column, String name, Map<String, String> params) {
        String start = params.get(name + "Start"), end = params.get(name + "End");
        var from = start == null ? null : Instant.parse(start);
        var to = end == null ? null : Instant.parse(end);
        if (from != null && to != null && from.isAfter(to)) throw invalid();
        if (from != null) {
            where.append(" AND ").append(column).append(">=:").append(name).append("Start");
            parameters.put(name + "Start", from.atOffset(ZoneOffset.UTC));
        }
        if (to != null) {
            where.append(" AND ").append(column).append("<=:").append(name).append("End");
            parameters.put(name + "End", to.atOffset(ZoneOffset.UTC));
        }
    }

    void filter(Map<String, String> input) {
        var params = new HashMap<>(input);
        params.values().removeIf(String::isBlank);
        if (params.values().stream().anyMatch(v -> v.length() > 512 || v.indexOf('\0') >= 0)) throw invalid();
        try {
            if (params.containsKey("accountId")) exact(kind.owner, "accountId", UUID.fromString(params.get("accountId")));
            if (params.containsKey("result")) {
                int result = Integer.parseInt(params.get("result"));
                if (result != 0 && result != 1) throw invalid();
                exact("result", "result", result);
            }
            exact("session_id", "sessionId", params.get("sessionId"));
            exact("trace_id", "traceId", params.get("traceId"));
            contains("username", "username", params.get("username"));
            contains(kind.ip, "clientIp", params.get("clientIp"));
            contains("country_name", "countryName", params.get("countryName"));
            contains("province_name", "provinceName", params.get("provinceName"));
            contains("city_name", "cityName", params.get("cityName"));
            interval(kind.time, kind.timeField, params);
            interval("created_at", "createTime", params);
            switch (kind) {
                case LOGIN -> {
                    exact("event_type", "eventType", params.get("eventType"));
                    exact("login_method", "loginMethod", params.get("loginMethod"));
                    exact("stage", "stage", params.get("stage"));
                    outcome(params.getOrDefault("outcomeCode", params.get("failureCode")));
                }
                case API -> {
                    exact("request_method", "requestMethod", params.get("requestMethod"));
                    contains("request_uri", "requestUri", params.get("requestUri"));
                    for (String name : List.of("businessCode", "httpStatus")) {
                        if (params.containsKey(name)) exact(name.equals("httpStatus") ? "http_status" : "business_code",
                                name, Integer.parseInt(params.get(name)));
                    }
                    long min = Long.parseLong(params.getOrDefault("costTimeMin", "0"));
                    long max = Long.parseLong(params.getOrDefault("costTimeMax", Long.toString(Long.MAX_VALUE)));
                    if (min < 0 || min > max) throw invalid();
                    if (params.containsKey("costTimeMin") || params.containsKey("costTimeMax")) {
                        where.append(" AND cost_time_ms BETWEEN :min AND :max");
                        parameters.put("min", min);
                        parameters.put("max", max);
                    }
                }
                case OPERATION -> {
                    exact(MODULE, "moduleName", params.get("moduleName"));
                    contains("action", "actionName", params.get("actionName"));
                    exact(TYPE, "operationType", params.get("operationType"));
                    exact(TARGET_TYPE, "targetType", OperationAudit.target(params.get("targetType")));
                    exact(TARGET_ID, "targetId", params.get("targetId"));
                    outcome(params.get("outcomeCode"));
                }
            }
        } catch (IllegalArgumentException | DateTimeParseException malformed) {
            throw invalid();
        }
    }

    JdbcClient.StatementSpec select(JdbcClient jdbc, String fields, String suffix) {
        return jdbc.sql("SELECT " + fields + " FROM " + kind.table + where + suffix).params(parameters);
    }

    // Keep page and total on one statement snapshot. Separate subplans let the limited page seek its index.
    JdbcClient.StatementSpec page(JdbcClient jdbc, String fields, Cursor seek, long skip) {
        String source = " FROM " + kind.table + where;
        String order = " ORDER BY " + kind.time + " DESC,id DESC LIMIT :limit";
        String totals = "SELECT count(*) AS total" + source;
        String page = "SELECT " + fields;
        String join = "true";
        if (seek != null) {
            page += source + " AND (" + kind.time + ",id)<(:when,:atId)" + order;
            parameters.put("when", seek.time().atOffset(ZoneOffset.UTC));
            parameters.put("atId", seek.id());
        } else if (skip > 0) {
            page += " FROM " + kind.table;
            join = jump(source, order + " OFFSET :skip");
            parameters.put("skip", skip);
        } else {
            page += source + order;
            if (textSearch || !Collections.disjoint(EXACT_SEARCH, parameters.keySet())) {
                return firstFilteredPage(jdbc, page, totals);
            }
        }
        return jdbc.sql("SELECT totals.total, rows.* FROM (" + totals + ") totals"
                + " LEFT JOIN (" + page + ") rows ON " + join
                + " ORDER BY rows.event_at DESC, rows.id DESC").params(parameters);
    }

    // Only an unskipped first page without a lookahead proves the exact total. Avoid rescanning those matches.
    private JdbcClient.StatementSpec firstFilteredPage(JdbcClient jdbc, String page, String totals) {
        return jdbc.sql("""
                WITH page_rows AS MATERIALIZED (%s)
                SELECT totals.total, rows.* FROM (
                    SELECT CASE WHEN count(*) < :limit THEN count(*) ELSE (%s) END AS total FROM page_rows
                ) totals LEFT JOIN page_rows rows ON true
                ORDER BY rows.event_at DESC, rows.id DESC
                """.formatted(page, totals)).params(parameters);
    }

    // Read keys from the nearer end, including the lookahead row. Only one CASE arm runs.
    // The reverse offset skips older rows; clamp both bounds for a partial final page.
    private String jump(String source, String forward) {
        return """
                rows.id = ANY(CASE
                    WHEN totals.total <= :skip THEN ARRAY[]::uuid[]
                    WHEN :skip <= totals.total - :skip THEN ARRAY(SELECT id%s%s)
                    ELSE ARRAY(SELECT id%s ORDER BY %s ASC,id ASC
                               LIMIT least(:limit, totals.total - :skip)
                               OFFSET greatest(0, totals.total - :skip - :limit))
                END)
                """.formatted(source, forward, source, kind.time);
    }

    static ApiException invalid() { return new ApiException(CommonErrorCode.BAD_REQUEST); }
}
