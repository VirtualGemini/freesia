package com.freesia.system.audit;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.audit.api.ClientAgent;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(LogManagementHttpTest.AuditFault.class)
class LogManagementHttpTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("audit_management").withUsername("freesia").withPassword("test-only");
    static final GenericContainer<?> VALKEY = new GenericContainer<>("valkey/valkey:8.1.6-alpine").withExposedPorts(6379);
    static { POSTGRES.start(); VALKEY.start(); }
    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("freesia.audit.queue-capacity", () -> 4);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", VALKEY::getHost);
        registry.add("spring.data.redis.port", () -> VALKEY.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }
    @Autowired MeterRegistry metrics;
    @Autowired JdbcClient jdbc;
    @LocalServerPort int port;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String token;
    @TestConfiguration
    static class AuditFault {
        static volatile boolean failSuccess;
        static volatile boolean failCreation;
        static volatile CountDownLatch entered;
        static volatile CountDownLatch release;
        @EventListener
        void audit(OperationAudit event) {
            if (event.success() && failCreation && event.action().equals("system:organization:create")) {
                throw new IllegalStateException("test-only-secret");
            }
            if (event.success() && failSuccess && event.action().equals("system:log:login:delete")) {
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            }
            if (event.success() && event.action().equals("system:log:login:clean") && entered != null) {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Audit test timeout");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }
        }
    }

    @BeforeAll
    void signInThroughThePublicInitializationAndLoginFlows() throws Exception {
        Path secret = temporary.resolve("initial-password");
        Files.writeString(secret, "Audit-initial-password!");
        Path output = temporary.resolve("bootstrap.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin", "--username=audit-owner",
                "--password-file=" + secret, "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + VALKEY.getHost(),
                "--spring.data.redis.port=" + VALKEY.getMappedPort(6379), "--spring.main.banner-mode=off");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(40, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
        var login = call("POST", "/api/auth/login", null,
                "{\"userName\":\"audit-owner\",\"password\":\"Audit-initial-password!\"}");
        assertThat(login.statusCode()).isEqualTo(200);
        token = json.readTree(login.body()).path("data").path("token").asString();
    }

    private String createOrganization(String parent, String code, String name) throws Exception {
        return data(call("POST", "/api/organization", token, json.writeValueAsString(Map.of(
                "parentId", parent, "code", code, "name", name, "sort", 0)))).asString();
    }

    private String createRole(String code, String scope, List<String> menus, List<String> grants) throws Exception {
        var use = new ArrayList<String>();
        var grant = new ArrayList<String>();
        for (var item : data(call("GET", "/api/role/permission-options", token, null))) {
            String permission = item.path("authMark").asString();
            if (menus.contains(permission)) use.add(item.path("id").asString());
            if (grants.contains(permission)) grant.add(item.path("id").asString());
        }
        assertThat(use).hasSameSizeAs(menus);
        assertThat(grant).hasSameSizeAs(grants);
        return data(call("POST", "/api/role", token, json.writeValueAsString(Map.of(
                "roleCode", code, "roleName", code, "description", "", "enabled", true, "dataScope", scope,
                "customOrganizationIds", List.of(), "menuIds", use, "grantMenuIds", grant)))).asString();
    }

    private static final String BROWSER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36";

    private HttpResponse<String> call(String method, String path, String access, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("User-Agent", BROWSER)
                .header("Accept-Language", "en").header("X-Freesia-CSRF", "1")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (access != null) request.header("Authorization", access);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    private static final List<String> KINDS = List.of("login", "operation", "api");

    private JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private void assertDetail(JsonNode summary, HttpResponse<String> response, String userAgent) {
        assertThat(summary.has("userAgent")).isFalse();
        var detail = (ObjectNode) data(response);
        assertThat(detail.get("userAgent")).isEqualTo(json.valueToTree(userAgent));
        detail.remove("userAgent");
        assertThat(detail).isEqualTo(summary);
    }

    private static String trace(HttpResponse<String> response) {
        return response.headers().firstValue("X-Trace-Id").orElseThrow();
    }

    private JsonNode list(String actor, String kind, String params) throws Exception {
        return data(call("GET", "/api/log/" + kind + "/list?" + params, actor, null));
    }

    private JsonNode record(String kind, HttpResponse<String> response) throws Exception {
        String trace = trace(response);
        for (int i = 0; i < 40; i++) {
            var rows = list(token, kind, "traceId=" + trace).path("records");
            if (!rows.isEmpty()) return rows.get(0);
            Thread.sleep(25);
        }
        throw new AssertionError("Missing " + kind + " for " + trace + ", lost " + count("write.failed"));
    }

    private double count(String metric) {
        return metrics.get("freesia.audit.api." + metric).counter().count();
    }

    private HttpResponse<String> login(String name, String password) throws Exception {
        return call("POST", "/api/auth/login", null,
                json.writeValueAsString(Map.of("userName", name, "password", password)));
    }

    private HttpResponse<String> ownerLogin() throws Exception {
        return login("audit-owner", "Audit-initial-password!");
    }

    @Test
    void realEventsAreLinkedRedactedAndStableWithoutRecursiveCapture() throws Exception {
        var session = ownerLogin();
        String temporaryToken = data(session).path("token").asString();
        var login = record("login", session);
        String sid = login.path("sessionId").asString();
        assertThat(sid).isNotBlank();
        assertThat(login.path("eventTime").asString()).endsWith("Z");
        assertThat(login.path("clientIp").asString()).isNotEmpty();
        assertThat(login.path("eventType").asString()).isEqualTo("LOGIN");
        var api = record("api", session);
        assertThat(api.path("sessionId").asString()).isEqualTo(sid);
        assertThat(api.path("requestUri").asString()).isEqualTo("/api/auth/login");
        assertThat(api.path("businessCode").asInt()).isEqualTo(200);
        var failure = login("audit-owner", "invalid-passphrase");
        var failedLogin = record("login", failure);
        assertThat(failedLogin.path("result").asInt()).isZero();
        assertThat(failedLogin.path("stage").asString()).isNotBlank();
        assertThat(failedLogin.path("outcomeCode").asString()).isNotBlank();
        var activity = call("POST", "/api/session/activity", temporaryToken, null);
        assertThat(activity.statusCode()).isEqualTo(200);
        var denied = call("GET", "/api/role/list?password=never-stored", null, null);
        assertThat(denied.statusCode()).isEqualTo(401);
        var anonymous = record("api", denied);
        assertThat(anonymous.path("accountId").isNull()).isTrue();
        assertThat(anonymous.path("httpStatus").asInt()).isEqualTo(401);
        assertThat(anonymous.path("businessCode").asInt()).isEqualTo(10003);
        var invalid = call("POST", "/api/organization", temporaryToken, "{");
        assertThat(record("api", invalid).path("httpStatus").asInt()).isEqualTo(400);
        for (String kind : KINDS) {
            String text = jdbc.sql("SELECT string_agg(row_to_json(l)::text,',') FROM freesia.sys_" + kind + "_log l")
                    .query(String.class).single();
            assertThat(text).doesNotContain(temporaryToken, "invalid-passphrase", "never-stored", "Audit-initial-password!");
        }
        var read = call("GET", "/api/log/login/" + login.path("id").asString(), temporaryToken, null);
        assertDetail(login, read, BROWSER);
        var observed = record("operation", read);
        assertThat(observed.path("actionName").asString()).isEqualTo("system:log:login:query");
        assertThat(observed.path("costTimeMs").isNumber()).isTrue();
        assertThat(observed.path("costTimeMs").asLong()).isNotNegative();
        assertThat(observed.path("sessionId").asString()).isEqualTo(sid);
        var refresh = call("GET", "/api/log/operation/list?current=1&size=10", temporaryToken, null);
        var options = call("OPTIONS", "/api/account/info", null, null);
        var docs = call("GET", "/api/v3/api-docs", null, null);
        var asset = call("GET", "/api/assets/test.png", null, null);
        var logout = call("POST", "/api/auth/logout", temporaryToken, null);
        assertThat(record("login", logout).path("eventType").asString()).isEqualTo("LOGOUT");
        record("api", logout);
        for (var response : List.of(refresh, read, options, docs, asset, activity)) {
            assertThat(list(token, "api", "traceId=" + trace(response)).path("total").asInt()).isZero();
        }
        assertThat(list(token, "operation", "traceId=" + trace(refresh)).path("total").asInt()).isZero();
        var first = list(token, "login", "sessionId=" + sid + "&size=1");
        assertThat(first.path("total").asInt()).isEqualTo(2);
        var next = list(token, "login", "sessionId=" + sid + "&current=2&size=1&cursor=" + first.path("nextCursor").asString());
        assertThat(next.path("records").get(0)).isEqualTo(login);
        var filtered = list(token, "api", "httpStatus=401&businessCode=10003&requestMethod=GET&traceId=" + trace(denied));
        assertThat(filtered.path("total").asInt()).isOne();
        assertThat(data(call("GET", "/api/log/api/http-statuses", token, null)).toString()).contains("401");
        for (String bad : List.of("eventTimeStart=invalid", "size=201", "cursor=!", "result=5")) {
            assertThat(call("GET", "/api/log/login/list?" + bad, token, null).statusCode()).isEqualTo(400);
        }
    }

    @Test
    void historicalUserAgentsAreCheckedForDetailsAndNeverRewrittenOrIncludedInLists() throws Exception {
        var login = ownerLogin();
        String path = "/api/log/login/" + record("login", login).path("id").asString();
        var cases = Map.of(
                BROWSER, "Chrome/macOS",
                "python-urllib/3.12", "Unknown/Unknown",
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Chrome/122.0 legacy-marker", "Chrome/macOS",
                "Edge/Windows/Desktop", "Edge/Windows",
                "python-requests/2.33.0 legacy-marker", "Unknown/Unknown",
                "Private/Untrusted/Header", "Unknown/Unknown");
        for (var entry : cases.entrySet()) {
            jdbc.sql("UPDATE freesia.sys_login_log SET user_agent=? WHERE trace_id=?")
                    .param(entry.getKey()).param(trace(login)).update();
            var row = record("login", login);
            assertThat(row.path("browser").asString() + "/" + row.path("os").asString()).isEqualTo(entry.getValue());
            String value = entry.getKey();
            boolean available = BROWSER.equals(value) || "python-urllib/3.12".equals(value);
            assertDetail(row, call("GET", path, token, null), available ? value : null);
            assertThat(row.toString()).doesNotContain("legacy-marker", "Untrusted", "userAgent");
            assertThat(jdbc.sql("SELECT user_agent FROM freesia.sys_login_log WHERE trace_id=?")
                    .param(trace(login)).query(String.class).single()).isEqualTo(entry.getKey());
        }
    }

    @Test
    void onlyBoundedClientDescriptionsSurviveCaptureAndHistoricalReads() {
        for (String header : List.of(BROWSER, "Mozilla/5.0 (X11; Linux x86_64; rv:135.0) Gecko/20100101 Firefox/135.0",
                "Mozilla/5.0 (Linux; Android 10; K) Chrome/158.0.0.0 Mobile Safari/537.36",
                "curl/8.2.1", "python-urllib/3.12", "Java-http-client/25")) {
            assertThat(ClientAgent.forDetail(ClientAgent.encode(header))).isEqualTo(header);
        }
        for (String value : List.of("Chrome/123 test-header", "Chrome/123 (Bearer private)", "Chrome/123 (cookie: private)",
                "Chrome/123 (password=private)", "Chrome/123\r\nprivate", "Chrome/123 (api_key: private)",
                "Chrome/123 (Token: private)", "Chrome/macOS/Desktop", "", " ")) {
            assertThat(ClientAgent.forDetail(value)).isNull();
            assertThat(ClientAgent.forDetail(ClientAgent.encode(value))).isNull();
        }
        String tooLong = "Client/1." + "0".repeat(520);
        assertThat(ClientAgent.encode(tooLong)).isEqualTo(tooLong.substring(0, 512));
        assertThat(ClientAgent.forDetail(null)).isNull();
    }

    @Test
    void singleBatchAndAllArePhysicalAndRecordTheirOwnOutcome() throws Exception {
        for (String kind : KINDS) {
            for (int i = 0; i < 3; i++) {
                var signed = ownerLogin();
                data(signed);
                record("api", signed);
                record("login", signed);
                data(call("POST", "/api/auth/logout", data(signed).path("token").asString(), null));
            }
            String path = "/api/log/" + kind;
            var rows = list(token, kind, "size=3").path("records");
            var a = rows.get(0).path("id").asString();
            var b = rows.get(1).path("id").asString();
            var c = rows.get(2).path("id").asString();
            String remove = path + "/delete-batch?ids=";
            assertThat(data(call("DELETE", remove + a, token, null)).asInt()).isOne();
            var stale = call("DELETE", remove + a + "&ids=" + b, token, null);
            assertThat(stale.statusCode()).isEqualTo(409);
            assertThat(record("operation", stale).path("result").asInt()).isZero();
            assertThat(data(call("DELETE", remove + b + "&ids=" + c, token, null)).asInt()).isEqualTo(2);
            for (String id : List.of(a, b, c)) {
                assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_" + kind + "_log WHERE id=?")
                        .param(UUID.fromString(id)).query(Integer.class).single()).isZero();
            }
            assertThat(call("DELETE", path + "/clean", token, null).statusCode()).isEqualTo(400);
            assertThat(call("DELETE", path + "/clean?confirm=true&result=0", token, null).statusCode()).isEqualTo(400);
            list(token, kind, "username=missing");
            var clean = call("DELETE", path + "/clean?confirm=true", token, null);
            assertThat(data(clean).asLong()).isPositive();
            assertThat(list(token, kind, "").path("total").asInt()).isEqualTo(kind.equals("operation") ? 1 : 0);
            assertThat(record("operation", clean).path("actionName").asString()).isEqualTo("system:log:" + kind + ":clean");
        }
    }

    @Test
    void successAuditFailureRollsBackDeletionAndCleanDoesNotSwallowLaterEvents() throws Exception {
        var logged = record("login", ownerLogin());
        String id = logged.path("id").asString();
        AuditFault.failSuccess = true;
        try {
            var failed = call("DELETE", "/api/log/login/delete-batch?ids=" + id, token, null);
            assertThat(failed.statusCode()).isEqualTo(503);
            assertThat(record("operation", failed).path("result").asInt()).isZero();
            assertDetail(logged, call("GET", "/api/log/login/" + id, token, null), BROWSER);
        } finally {
            AuditFault.failSuccess = false;
        }
        AuditFault.entered = new CountDownLatch(1);
        AuditFault.release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var clear = executor.submit(() -> call("DELETE", "/api/log/login/clean?confirm=true", token, null));
            HttpResponse<String> later;
            try {
                assertThat(AuditFault.entered.await(5, TimeUnit.SECONDS)).isTrue();
                later = ownerLogin();
                data(later);
            } finally {
                AuditFault.release.countDown();
                AuditFault.entered = null;
            }
            assertThat(data(clear.get()).asInt()).isPositive();
            assertThat(record("login", later).path("username").asString()).isEqualTo("audit-owner");
        }
    }

    private String member(String name, String org, String role) throws Exception {
        return data(call("POST", "/api/account", token, json.writeValueAsString(Map.of(
                "username", name, "password", "member-only", "organizationId", org, "roleIds", List.of(role))))).asString();
    }

    @Test
    void eventTimeScopeSurvivesTransferAndRemovalAndGrantRightsDoNotAuthorizeUse() throws Exception {
        String root = data(call("GET", "/api/organization/tree", token, null)).get(0).path("id").asString();
        String local = createOrganization(root, "AUDIT", "Audit");
        String other = createOrganization(root, "OTHER", "Other");
        var permissions = KINDS.stream().flatMap(kind -> java.util.stream.Stream.of("query", "delete", "clean")
                .map(action -> "system:log:" + kind + ":" + action)).toList();
        String orgRole = createRole("AUDIT_ORG", "ORG", permissions, List.of());
        String selfRole = createRole("AUDIT_SELF", "SELF", permissions, List.of());
        String delegator = createRole("AUDIT_GRANT", "ALL", List.of("system:organization:query"), permissions);
        member("local-viewer", local, orgRole);
        member("other-viewer", other, orgRole);
        member("delegator", local, delegator);
        String id = member("operator", local, selfRole);
        String here = data(login("local-viewer", "member-only")).path("token").asString();
        String there = data(login("other-viewer", "member-only")).path("token").asString();
        String grant = data(login("delegator", "member-only")).path("token").asString();
        var signed = login("operator", "member-only");
        String operator = data(signed).path("token").asString();
        String sid = record("login", signed).path("sessionId").asString();
        var forbidden = call("GET", "/api/role/list", operator, null);
        assertThat(record("api", forbidden).path("httpStatus").asInt()).isEqualTo(403);
        var anonymous = call("GET", "/api/role/list", null, null);
        record("api", anonymous);
        assertThat(list(here, "api", "traceId=" + trace(anonymous)).path("total").asInt()).isZero();
        var own = call("GET", "/api/log/login/list?sessionId=" + sid, operator, null);
        assertThat(data(own).path("total").asInt()).isOne();
        record("api", ownerLogin());
        var loginOptions = data(call("GET", "/api/log/login/filter-options", operator, null));
        assertThat(loginOptions.path("stages").toString()).contains("password");
        assertThat(loginOptions.path("outcomeCodes").toString()).contains("SUCCESS");
        String options = "/api/log/operation/filter-options";
        assertThat(data(call("GET", options, operator, null)).path("modules").toString()).isEqualTo("[\"log\"]");
        assertThat(data(call("GET", options, here, null)).path("outcomeCodes").toString()).contains("OK");
        assertThat(data(call("GET", options, there, null)).path("modules").isEmpty()).isTrue();
        assertThat(call("GET", options, grant, null).statusCode()).isEqualTo(403);
        assertThat(list(operator, "operation", "moduleName=lo").path("total").asInt()).isZero();
        assertThat(list(operator, "operation", "moduleName=log&outcomeCode=OK").path("total").asInt()).isPositive();
        for (String kind : KINDS) {
            var row = record(kind, kind.equals("operation") ? own : signed);
            String path = "/api/log/" + kind + "/";
            String rowId = row.path("id").asString();
            String query = "sessionId=" + sid + "&traceId=" + row.path("traceId").asString();
            assertThat(list(operator, kind, query).path("total").asInt()).isOne();
            assertThat(list(here, kind, query).path("total").asInt()).isOne();
            assertThat(list(there, kind, query).path("total").asInt()).isZero();
            assertThat(call("GET", path + rowId, there, null).statusCode()).isEqualTo(404);
            assertThat(call("GET", path + "list", grant, null).statusCode()).isEqualTo(403);
            assertThat(call("DELETE", path + "clean?confirm=true", grant, null).statusCode()).isEqualTo(403);
            assertThat(call("DELETE", path + "clean?confirm=true", here, null).statusCode()).isEqualTo(403);
            assertThat(call("DELETE", path + "delete-batch?ids=" + rowId, there, null).statusCode()).isEqualTo(409);
            var hidden = list(token, kind, "username=audit-owner").path("records").get(0);
            String batch = path + "delete-batch?ids=" + rowId + "&ids=" + hidden.path("id").asString();
            assertThat(call("DELETE", batch, here, null).statusCode()).isEqualTo(409);
            assertDetail(row, call("GET", path + rowId, here, null), BROWSER);
            assertThat(list(operator, kind, "username=local-viewer").path("total").asInt()).isZero();
        }
        data(call("PUT", "/api/account/" + id + "/organization", token, "{\"organizationId\":\"" + other + "\"}"));
        data(call("PUT", "/api/account/" + id + "/status", token, "{\"enabled\":false}"));
        var preview = data(call("GET", "/api/account/deletion-preview?ids=" + id, token, null));
        data(call("DELETE", "/api/account/" + id, token,
                json.writeValueAsString(Map.of("confirmationToken", preview.path("confirmationToken").asString()))));
        for (String kind : KINDS) {
            var old = list(here, kind, "sessionId=" + sid + "&accountId=" + id).path("records").get(0);
            assertThat(old.path("organizationId").asString()).isEqualTo(local);
            assertThat(old.path("username").asString()).isEqualTo("operator");
            assertThat(list(there, kind, "sessionId=" + sid).path("total").asInt()).isZero();
            assertThat(data(call("DELETE", "/api/log/" + kind + "/delete-batch?ids=" + old.path("id").asString(),
                    here, null)).asInt()).isOne();
        }
    }

    @Test
    void serverErrorsAreCapturedWithoutExceptionTextHeadersOrPayloads() throws Exception {
        String root = data(call("GET", "/api/organization/tree", token, null)).get(0).path("id").asString();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/organization?x=test-query"))
                .header("Content-Type", "application/json").header("X-Freesia-CSRF", "1").header("Authorization", token)
                .header("Cookie", "example=test-cookie").header("User-Agent", "Chrome/123 test-header")
                .header("X-Forwarded-For", "198.51.100.17")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                        "parentId", root, "code", "FAULT", "name", "test-payload", "sort", 0)))).build();
        AuditFault.failCreation = true;
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } finally {
            AuditFault.failCreation = false;
        }
        assertThat(response.statusCode()).isEqualTo(500);
        var api = record("api", response);
        assertThat(api.path("httpStatus").asInt()).isEqualTo(500);
        assertThat(api.path("result").asInt()).isZero();
        assertThat(api.path("clientIp").asString()).isNotEqualTo("198.51.100.17");
        assertThat(api.path("browser").asString()).isEqualTo("Chrome");
        var audit = record("operation", response);
        assertThat(audit.path("result").asInt()).isZero();
        assertThat(audit.path("costTimeMs").isNumber()).isTrue();
        assertThat(audit.path("clientIp")).isEqualTo(api.path("clientIp"));
        for (var kind : List.of("api", "operation")) {
            var raw = jdbc.sql("SELECT row_to_json(l)::text FROM freesia.sys_" + kind + "_log l WHERE trace_id=?")
                    .param(trace(response)).query(String.class).single();
            assertThat(raw).doesNotContain(token, "test-cookie", "test-header", "test-query", "test-payload", "test-only-secret");
        }
    }

    @Test
    void queuePressureAndStorageErrorsAreDistinctAndLeaveManagementOperational() throws Exception {
        double full = count("queue.full");
        double failed = count("write.failed");
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("LOCK TABLE freesia.sys_api_log IN ACCESS EXCLUSIVE MODE");
            for (int i = 0; i < 12; i++) data(call("GET", "/api/account/info", token, null));
            assertThat(count("queue.full")).isGreaterThan(full);
            assertThat(count("write.failed")).isEqualTo(failed);
            connection.rollback();
        }
        for (int i = 0; i < 60 && metrics.get("freesia.audit.api.queue.depth").gauge().value() > 0; i++) Thread.sleep(20);
        jdbc.sql("ALTER TABLE freesia.sys_api_log ADD CONSTRAINT reject_access CHECK (false) NOT VALID").update();
        try {
            String root = data(call("GET", "/api/organization/tree", token, null)).get(0).path("id").asString();
            var created = call("POST", "/api/organization", token, "{\"parentId\":\"" + root + "\",\"code\":\"LOSS\",\"name\":\"Loss\",\"sort\":0}");
            data(created);
            assertThat(record("operation", created).path("result").asInt()).isOne();
            for (int i = 0; i < 60 && count("write.failed") == failed; i++) Thread.sleep(20);
            assertThat(count("write.failed")).isGreaterThan(failed);
        } finally {
            jdbc.sql("ALTER TABLE freesia.sys_api_log DROP CONSTRAINT reject_access").update();
        }
        record("api", call("GET", "/api/account/info", token, null));
    }
}
