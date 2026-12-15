package com.freesia.system.audit.internal.management.query;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.api.AuditAuthority.Scope;
import com.freesia.system.audit.internal.management.dto.LogKind;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Same predicate for counts, pages, details, candidates and targets. No client SQL fragments. */
final class LogConditions {
    static final String MODULE = "split_part(action, ':', 2)";
    static final String TYPE = """
            CASE WHEN split_part(action, ':', -1) IN ('query','detail','observations') THEN 'QUERY'
                 WHEN split_part(action, ':', -1) IN ('create','upload') THEN 'CREATE'
                 WHEN split_part(action, ':', -1) IN ('delete','delete-batch') THEN 'DELETE'
                 WHEN split_part(action, ':', -1)='clean' THEN 'CLEAN'
                 WHEN split_part(action, ':', -1) LIKE 'force%' THEN 'FORCE'
                 WHEN split_part(action, ':', -1) IN ('update','save','enable','disable','transfer','status','permission')
                      THEN 'UPDATE' ELSE 'OTHER' END""";
    private final LogKind kind;
    private final StringBuilder where = new StringBuilder(" WHERE true");
    private final Map<String, Object> parameters = new HashMap<>();

    LogConditions(LogKind kind, Scope scope) {
        this.kind = kind;
        if (scope.all()) return;
        var alternatives = new ArrayList<String>();
        if (scope.self()) {
            alternatives.add(kind.owner + "=:viewer");
            parameters.put("viewer", scope.actor());
        }
        if (!scope.organizations().isEmpty()) {
            alternatives.add("organization_id IN (:orgs)");
            parameters.put("orgs", scope.organizations());
        }
        where.append(alternatives.isEmpty() ? " AND false" : " AND (" + String.join(" OR ", alternatives) + ")");
    }

    LogConditions exact(String column, String name, Object value) {
        if (value != null) {
            where.append(" AND ").append(column).append("=:").append(name);
            parameters.put(name, value);
        }
        return this;
    }

    private void contains(String column, String name, String value) {
        if (value != null) {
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
            parameters.put(name + "Start", from.atOffset(java.time.ZoneOffset.UTC));
        }
        if (to != null) {
            where.append(" AND ").append(column).append("<=:").append(name).append("End");
            parameters.put(name + "End", to.atOffset(java.time.ZoneOffset.UTC));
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
                    exact("outcome_code", "outcomeCode", params.getOrDefault("outcomeCode", params.get("failureCode")));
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
                    contains(MODULE, "moduleName", params.get("moduleName"));
                    contains("action", "actionName", params.get("actionName"));
                    exact(TYPE, "operationType", params.get("operationType"));
                    exact("target_type", "targetType", params.get("targetType"));
                    exact("target_id", "targetId", params.get("targetId"));
                    exact("outcome_code", "outcomeCode", params.get("outcomeCode"));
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
    JdbcClient.StatementSpec page(JdbcClient jdbc, String fields, String suffix) {
        String source = " FROM " + kind.table + where;
        return jdbc.sql("SELECT totals.total, rows.* FROM (SELECT count(*) AS total" + source + ") totals"
                + " LEFT JOIN (SELECT " + fields + source + suffix + ") rows ON true"
                + " ORDER BY rows.event_at DESC, rows.id DESC").params(parameters);
    }

    static ApiException invalid() { return new ApiException(CommonErrorCode.BAD_REQUEST); }
}
