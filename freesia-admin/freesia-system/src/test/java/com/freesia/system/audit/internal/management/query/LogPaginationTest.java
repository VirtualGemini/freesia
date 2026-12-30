package com.freesia.system.audit.internal.management.query;

import com.freesia.common.error.ApiException;
import com.freesia.framework.security.DataRange;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.audit.internal.management.dto.LogKind;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext
@Transactional
class LogPaginationTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource static void config(DynamicPropertyRegistry registry) { ENV.register(registry); }
    @Autowired JdbcClient jdbc;
    @Autowired LogQueries logs;
    private final UUID org = UUID.randomUUID();
    private final DataRange scope = new DataRange(UUID.randomUUID(), false, false, Set.of(org));

    private void seed(LogKind kind, int count) {
        String columns = switch (kind) {
            case LOGIN -> "event_type,outcome_code,client_ip";
            case OPERATION -> "action,outcome_code";
            case API -> "request_method,request_uri,client_ip,http_status,cost_time_ms";
        };
        String values = switch (kind) {
            case LOGIN -> "'LOGIN','OK','127.0.0.1'";
            case OPERATION -> "'system:role:query','OK'";
            case API -> "'GET','/api/brand','127.0.0.1',200,1";
        };
        // Ties cross page boundaries. Rows outside the scope and filter interleave with matches.
        jdbc.sql("INSERT INTO " + kind.table + "(organization_id,username,result," + kind.time + "," + columns + ")"
                + " SELECT CASE WHEN n%3=0 THEN :org ELSE uuidv7() END,"
                + " CASE WHEN n%2=0 THEN 'Reader' ELSE 'Other' END,1,"
                + " now() - (n/24)*interval '1 second'," + values + " FROM generate_series(1,:count) n")
                .param("org", org).param("count", count * 6).update();
    }

    private List<UUID> expected(LogKind kind) {
        return jdbc.sql("SELECT id FROM " + kind.table + " WHERE organization_id=? AND username='Reader'"
                + " ORDER BY " + kind.time + " DESC,id DESC").param(org).query(UUID.class).list();
    }

    @ParameterizedTest
    @EnumSource(LogKind.class)
    void everyJumpMatchesScopedOrderIncludingLookaheadPartialAndEmptyPages(LogKind kind) {
        seed(kind, 53);
        var ids = expected(kind);
        assertThat(ids).hasSize(53);
        for (int size : List.of(1, 7, 20, 52, 53, 200)) {
            for (int page = 1; page <= (53 + size - 1) / size + 1; page++) {
                var result = logs.list(kind, scope, Map.of("current", "" + page, "size", "" + size, "username", "EAD"));
                int start = Math.min(ids.size(), (page - 1) * size);
                int end = Math.min(ids.size(), start + size);
                assertThat(result.total()).isEqualTo(ids.size());
                assertThat(result.records()).extracting(LogRecord::id).containsExactlyElementsOf(ids.subList(start, end));
                assertThat(result.nextCursor() != null).isEqualTo(end < ids.size());
                if (result.nextCursor() != null) {
                    var next = logs.list(kind, scope, Map.of("current", "" + (page + 1), "size", "" + size,
                            "username", "EAD", "cursor", result.nextCursor()));
                    assertThat(next.total()).isEqualTo(ids.size());
                    assertThat(next.records()).extracting(LogRecord::id)
                            .containsExactlyElementsOf(ids.subList(end, Math.min(ids.size(), end + size)));
                }
            }
        }
        var beyond = logs.list(kind, scope, Map.of("current", "2147483647", "size", "200", "username", "EAD"));
        assertThat(beyond.total()).isEqualTo(53);
        assertThat(beyond.records()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(LogKind.class)
    void exactFiltersKeepScopedTotalsAcrossTheLookaheadBoundary(LogKind kind) {
        seed(kind, 22);
        String status = kind == LogKind.API ? ",http_status=500" : "";
        jdbc.sql("UPDATE " + kind.table + " SET trace_id='shared',session_id='batch',result=0"
                + status + " WHERE username='Reader'").update();
        var ids = expected(kind);
        assertThat(ids).hasSize(22);
        var codes = kind == LogKind.API
                ? Map.of("result", "0", "httpStatus", "500")
                : Map.of("result", "0");
        for (var filter : List.of(Map.of("traceId", "shared"), Map.of("sessionId", "batch"), codes)) {
            var params = new HashMap<>(filter);
            for (int size : List.of(23, 22, 21, 20)) {
                params.put("size", "" + size);
                var first = logs.list(kind, scope, params);
                assertThat(first.total()).isEqualTo(ids.size());
                assertThat(first.records()).extracting(LogRecord::id)
                        .containsExactlyElementsOf(ids.subList(0, Math.min(size, ids.size())));
                if (size >= ids.size()) {
                    assertThat(first.nextCursor()).isNull();
                } else {
                    assertThat(first.nextCursor()).isNotNull();
                    var next = new HashMap<>(params);
                    next.put("current", "2");
                    var jump = logs.list(kind, scope, next);
                    next.put("cursor", first.nextCursor());
                    var tail = logs.list(kind, scope, next);
                    assertThat(tail).isEqualTo(jump);
                    assertThat(tail.total()).isEqualTo(ids.size());
                    assertThat(tail.records()).extracting(LogRecord::id)
                            .containsExactlyElementsOf(ids.subList(size, ids.size()));
                    assertThat(tail.nextCursor()).isNull();
                }
            }
        }
        var empty = logs.list(kind, scope, Map.of("traceId", "shared", "result", "1"));
        assertThat(empty.total()).isZero();
        assertThat(empty.records()).isEmpty();
        assertThat(empty.nextCursor()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 20, 200})
    void uriTotalsIncludeMatchingRowsTiedWithAndBeyondTheLookahead(int size) {
        var global = DataRange.global(scope.actor());
        var filter = Map.of("requestUri", "文件/o'NEIL%_", "size", "" + size);
        String route = "/api/文件/O'Neil%_";
        // The oldest match in this group ties with the lookahead, even at the minimum page size.
        insertRoutes(size + 2, route, "2025-05-01");
        var ids = jdbc.sql("SELECT id FROM freesia.sys_api_log WHERE request_uri=? ORDER BY api_time DESC,id DESC")
                .param(route).query(UUID.class).list();
        var first = logs.list(LogKind.API, global, filter);
        assertThat(first.total()).isEqualTo(size + 2);
        assertThat(first.records()).extracting(LogRecord::id).containsExactlyElementsOf(ids.subList(0, size));
        assertThat(first.nextCursor()).isNotNull();

        // These are not matches: % and _ are literal. There are now size + 1 rows after the lookahead.
        insertRoutes(size, "/api/文件/O'NeilXYZ", "2025-04-30");
        assertThat(logs.list(LogKind.API, global, filter)).isEqualTo(first);
        insertRoutes(1, route, "2025-04-29");
        var updated = logs.list(LogKind.API, global, filter);
        assertThat(updated.total()).isEqualTo(size + 3);
        assertThat(updated.records()).isEqualTo(first.records());
        var next = new HashMap<>(filter);
        next.put("current", "2");
        next.put("cursor", updated.nextCursor());
        var second = logs.list(LogKind.API, global, next);
        assertThat(second.total()).isEqualTo(updated.total());
        assertThat(second.records().getFirst().id()).isEqualTo(ids.get(size));
        next.remove("cursor");
        assertThat(logs.list(LogKind.API, global, next)).isEqualTo(second);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 21, 22})
    void sparseUriSearchHonorsAdditionalFiltersAndScope(int matching) {
        insertRoutes(matching, "/api/old", "2025-01-01");
        insertRoutes(100, "/api/other", "2025-02-01");
        jdbc.sql("UPDATE freesia.sys_api_log SET organization_id=? WHERE request_uri='/api/old'").param(org).update();
        var global = DataRange.global(scope.actor());
        var filter = Map.of("requestUri", "/OLD");
        var first = logs.list(LogKind.API, global, filter);
        assertThat(first.total()).isEqualTo(matching);
        assertThat(first.records()).hasSize(20);
        assertThat(first.nextCursor() != null).isEqualTo(matching > 20);

        // An older match outside the scope or date range must not leak into the total.
        insertRoutes(1, "/api/old", "2024-12-31");
        assertThat(logs.list(LogKind.API, global, filter).total()).isEqualTo(matching + 1);
        assertThat(logs.list(LogKind.API, scope, filter).total()).isEqualTo(matching);
        assertThat(logs.list(LogKind.API, global, Map.of("requestUri", "/old",
                "apiTimeStart", "2025-01-01T00:00:00Z")).total()).isEqualTo(matching);
        assertThat(logs.list(LogKind.API, global, Map.of("requestUri", "absent")).total()).isZero();
    }

    private void insertRoutes(int count, String route, String date) {
        jdbc.sql("""
                INSERT INTO freesia.sys_api_log(result,api_time,request_method,request_uri,client_ip,http_status,cost_time_ms)
                SELECT 1,CAST(:date AS timestamp) AT TIME ZONE 'UTC','GET',:route,'127.0.0.1',200,1
                FROM generate_series(1,:count)
                """).param("date", date).param("route", route).param("count", count).update();
    }

    @ParameterizedTest
    @EnumSource(LogKind.class)
    void seekSurvivesBoundaryCleanupButDoesNotFreezeCountsOrGrants(LogKind kind) {
        seed(kind, 17);
        var ids = expected(kind);
        var page = logs.list(kind, scope, Map.of("current", "3", "size", "5", "username", "reader"));
        jdbc.sql("DELETE FROM " + kind.table + " WHERE id=?").param(ids.get(14)).update();
        seed(kind, 2); // New entries precede the deleted boundary.
        var params = Map.of("current", "4", "size", "5", "username", "reader", "cursor", page.nextCursor());
        var next = logs.list(kind, scope, params);
        assertThat(next.total()).isEqualTo(18);
        assertThat(next.records()).extracting(LogRecord::id).containsExactlyElementsOf(ids.subList(15, 17));
        assertThat(next.nextCursor()).isNull();
        var denied = logs.list(kind, new DataRange(scope.actor(), false, false, Set.of()), params);
        assertThat(denied.total()).isZero();
        assertThat(denied.records()).isEmpty();
        assertThat(logs.list(kind, scope, Map.of("username", "missing")).total()).isZero();
        assertThatThrownBy(() -> logs.list(kind, scope, Map.of("cursor", "!"))).isInstanceOf(ApiException.class);
    }
}
