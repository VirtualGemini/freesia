package com.freesia.system.audit.internal.management.query;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.data.cursor.Cursor;
import com.freesia.framework.security.DataRange;
import com.freesia.system.audit.api.ClientAgent;
import com.freesia.system.audit.internal.location.service.LocationLocalizer;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogOptions;
import com.freesia.system.audit.internal.management.dto.LogPage;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import com.freesia.system.audit.internal.operation.dto.OperationContexts;
import com.freesia.system.audit.internal.operation.dto.OperationObservation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.*;

@Component
public class LogQueries {
    private final JdbcClient jdbc;
    private final LocationLocalizer locations;
    public LogQueries(JdbcClient jdbc, LocationLocalizer locations) {
        this.jdbc = jdbc;
        this.locations = locations;
    }

    public LogPage list(LogKind kind, DataRange scope, Map<String, String> params) {
        int size = positive(params.getOrDefault("size", "20"), 200);
        int page = positive(params.getOrDefault("current", "1"), Integer.MAX_VALUE);
        var filter = new LogConditions(kind, scope);
        filter.filter(params);
        String order = " ORDER BY " + kind.time + " DESC,id DESC LIMIT :limit";
        var cursor = params.get("cursor");
        var seek = cursor == null ? null : Cursor.decode(cursor);
        String after = " AND (" + kind.time + ",id)<(:when,:atId)";
        var query = filter.page(jdbc, fields(kind, true), seek == null ? order + " OFFSET :skip" : after + order,
                seek == null && page > 1);
        if (seek == null) query.param("skip", (long) (page - 1) * size);
        else query.param("when", seek.time().atOffset(ZoneOffset.UTC)).param("atId", seek.id());
        return query.param("limit", size + 1).query(rs -> {
            rs.next(); // COUNT with a left join always returns at least one row.
            long total = rs.getLong("total");
            List<LogRecord> rows = new ArrayList<>(size);
            String next = null;
            do {
                if (rs.getObject("id") == null) break;
                if (rows.size() == size) {
                    var last = rows.getLast();
                    next = new Cursor(last.event().time(), last.id()).encode();
                    break;
                }
                rows.add(row(kind, rs, true));
            } while (rs.next());
            return new LogPage(rows, page, size, total, next);
        });
    }

    private static int positive(String text, int maximum) {
        try {
            int value = Integer.parseInt(text);
            if (value > 0 && value <= maximum) return value;
        } catch (NumberFormatException invalid) { /* same response as an out-of-range number */ }
        throw LogConditions.invalid();
    }

    public LogRecord.Detail detail(LogKind kind, DataRange scope, UUID id) {
        String projection = fields(kind, true) + (kind == LogKind.OPERATION ? ",operation_context" : "");
        return new LogConditions(kind, scope).exact("id", "id", id).select(jdbc, projection, "")
                .query((rs, n) -> new LogRecord.Detail(row(kind, rs, true), ClientAgent.forDetail(rs.getString("user_agent")),
                        kind == LogKind.OPERATION ? OperationContexts.read(rs.getString("target_type"), rs.getString("operation_context")) : null))
                .optional().orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND));
    }

    /** Existing observation endpoint remains restricted to one's own actions, within the effective range. */
    public List<OperationObservation> observations(DataRange scope, UUID target) {
        return new LogConditions(LogKind.OPERATION, scope).exact("actor_id", "actor", scope.actor())
                .exact(LogConditions.TARGET_ID, "target", target.toString())
                .select(jdbc, "action," + TARGETS + ",result,outcome_code,trace_id,occurred_at,correlation_id,source_ip",
                        " ORDER BY occurred_at DESC,id DESC LIMIT 100")
                .query((rs,n) -> new OperationObservation(rs.getString("action"), rs.getString("target_type"),
                        rs.getString("target_id"),rs.getInt("result")==1, LogCodes.outcome(rs.getString("outcome_code")),
                        rs.getString("trace_id"),rs.getTimestamp("occurred_at").toInstant(),
                        rs.getObject("correlation_id", UUID.class),rs.getString("source_ip"))).list();
    }

    public LogOptions options(LogKind kind, DataRange scope) {
        String label = switch (kind) {
            case LOGIN -> "stage";
            case OPERATION -> LogConditions.MODULE;
            case API -> throw LogConditions.invalid();
        };
        // One scoped scan, independent sets (not every combination of label and outcome).
        String groups = " GROUP BY GROUPING SETS ((" + label + "),(outcome_code))"
                + " HAVING btrim(" + label + ")<>'' OR btrim(outcome_code)<>'' ORDER BY 1";
        return new LogConditions(kind, scope).select(jdbc, label + ",outcome_code", groups).query(rs -> {
            var labels = new ArrayList<String>();
            var outcomes = new TreeSet<String>();
            while (rs.next()) {
                String value = rs.getString(1);
                if (value != null) labels.add(value);
                else outcomes.add(LogCodes.outcome(rs.getString(2)));
            }
            return kind == LogKind.LOGIN
                    ? new LogOptions(labels, List.of(), List.copyOf(outcomes))
                    : new LogOptions(List.of(), labels, List.copyOf(outcomes));
        });
    }

    public List<Integer> statuses(DataRange scope) {
        return new LogConditions(LogKind.API, scope).select(jdbc, "DISTINCT http_status", " ORDER BY http_status")
                .query(Integer.class).list();
    }

    /** Preserve original targets and the existing export schema; context is for online details only. */
    public List<LogRecord.Detail> archive(LogKind kind, java.time.Instant start, java.time.Instant end, LogRecord after, int limit) {
        return jdbc.sql("SELECT " + fields(kind, false) + " FROM " + kind.table + " l" + """
                 WHERE (created_at,id)>=(:cursorTime,:cursorId) AND created_at<:end AND NOT EXISTS (
                    SELECT 1 FROM freesia.sys_log_coverage c WHERE c.kind=:kind AND c.log_id=l.id)
                 ORDER BY created_at,id LIMIT :limit
                """).param("cursorTime", (after == null ? start : after.createTime()).atOffset(ZoneOffset.UTC))
                .param("cursorId", after == null ? new UUID(0,0) : after.id()).param("end", end.atOffset(ZoneOffset.UTC))
                .param("kind", kind.key).param("limit", limit)
                .query((rs,n) -> new LogRecord.Detail(row(kind, rs, false), ClientAgent.forDetail(rs.getString("user_agent")), null)).list();
    }

    private static final String TARGETS = LogConditions.TARGET_TYPE + " AS target_type,"
            + LogConditions.TARGET_ID + " AS target_id";

    private static String fields(LogKind kind, boolean display) {
        return "id,username,organization_id,session_id,trace_id,result,country_name,province_name,city_name,isp,"
                + "country_code,user_agent,created_at," + kind.owner + " AS subject_id," + kind.ip + " AS ip,"
                + kind.time + " AS event_at," + switch (kind) {
            case API -> "request_method,request_uri,http_status,business_code,cost_time_ms,request_size,response_size";
            case LOGIN -> "event_type,login_method,stage,outcome_code";
            case OPERATION -> "action," + (display ? TARGETS + "," + LogConditions.SYSTEM_ACTOR + " AS system_actor" : "target_type,target_id")
                    + ",outcome_code,correlation_id,cost_time_ms," + LogConditions.MODULE
                    + " AS module_name," + LogConditions.TYPE + " AS operation_type";
        };
    }

    private LogRecord row(LogKind kind, ResultSet rs, boolean localize) throws SQLException {
        var time = rs.getTimestamp("event_at").toInstant();
        String outcome = kind == LogKind.API ? null : rs.getString("outcome_code");
        String target = kind == LogKind.OPERATION ? rs.getString("target_type") : null;
        if (localize && outcome != null) outcome = LogCodes.outcome(outcome);
        LogRecord.Event event = switch (kind) {
            case API -> new LogRecord.Access(time, rs.getString("request_method"), rs.getString("request_uri"),
                    rs.getInt("http_status"), rs.getObject("business_code", Integer.class), rs.getLong("cost_time_ms"),
                    rs.getObject("request_size", Long.class), rs.getObject("response_size", Long.class));
            case LOGIN -> new LogRecord.Login(time, rs.getString("event_type"), rs.getString("login_method"),
                    rs.getString("stage"), outcome);
            case OPERATION -> new LogRecord.Operation(time, rs.getString("module_name"), rs.getString("action"),
                    rs.getString("operation_type"), target, rs.getString("target_id"),
                    outcome, rs.getObject("correlation_id", UUID.class),
                    rs.getObject("cost_time_ms", Long.class), localize && rs.getBoolean("system_actor") ? true : null);
        };
        var agent = ClientAgent.read(rs.getString("user_agent"));
        String code = rs.getString("country_code");
        var location = new LocationLocalizer.Names(rs.getString("country_name"), rs.getString("province_name"),
                rs.getString("city_name"));
        var translations = localize ? locations.translations(code, location) : null;
        if (localize) location = locations.current(translations);
        return new LogRecord(rs.getObject("id", UUID.class), rs.getObject("subject_id", UUID.class),
                rs.getString("username"), rs.getObject("organization_id", UUID.class), rs.getString("session_id"),
                rs.getString("trace_id"), rs.getInt("result"), rs.getString("ip"), location.country(),
                location.province(), location.city(), translations, rs.getString("isp"), code,
                agent.browser(), agent.os(), agent.device(), rs.getTimestamp("created_at").toInstant(), event);
    }
}
