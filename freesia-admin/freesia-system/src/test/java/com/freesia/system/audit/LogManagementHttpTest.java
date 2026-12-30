package com.freesia.system.audit;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.OperationAuditProbe;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import com.freesia.system.audit.api.ClientAgent;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.ArchivePeriod;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries;
import com.freesia.system.audit.internal.lifecycle.service.ArchiveWorker;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.freesia.system.RoleHttpFixture.configuredRole;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(LogManagementHttpTest.AuditFault.class)
@DirtiesContext
class LogManagementHttpTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();
    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("freesia.audit.worker-delay", () -> 600000);
        registry.add("freesia.audit.queue-capacity", () -> 4);
        ENV.register(registry);
    }
    @Autowired MeterRegistry metrics;
    @Autowired ArchiveWorker worker;
    @Autowired ArchiveQueries archiveQueries;

    @Autowired JdbcClient jdbc;
    @LocalServerPort int port;
    @TempDir static Path temporary;
    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    String token;
    @Import(OperationAuditProbe.Configuration.class)
    @TestConfiguration
    static class AuditFault implements OperationAuditProbe {
        static volatile boolean failCreation;
        static volatile String loseCommit;
        static volatile boolean injected;
        static volatile boolean rejectFailure;
        @Override public void beforeOperation(OperationAudit event) {
            if (event.success() && event.action().equals(loseCommit))
                OperationAuditProbe.failAfterCommit(() -> injected = true);
            if (!event.success() && rejectFailure && event.action().equals("settings:log:retention"))
                throw new IllegalStateException("fixture audit unavailable");
            if (event.success() && failCreation && event.action().equals("system:organization:create")) {
                throw new IllegalStateException("test-only-secret");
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
                "--password-file=" + secret, "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(),
                "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=" + ENV.redisHost(),
                "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase(), "--spring.main.banner-mode=off");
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

    private String createRole(String code, String scope, List<String> menus) throws Exception {
        var use = new ArrayList<String>();
        for (var item : data(call("GET", "/api/role/permission-options", token, null))) {
            String permission = item.path("authMark").asString();
            if (menus.contains(permission)) use.add(item.path("id").asString());
        }
        assertThat(use).hasSameSizeAs(menus);
        return configuredRole((method, path, body) -> data(call(method, path, token, json.writeValueAsString(body))),
                code, code, scope, List.of(), use);
    }

    private static final String BROWSER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36";

    private HttpResponse<String> call(String method, String path, String access, String body) throws Exception {
        return call(method, path, access, body, "en");
    }

    private HttpResponse<String> call(String method, String path, String access, String body, String language) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("User-Agent", BROWSER)
                .header("Accept-Language", language).header("X-Freesia-CSRF", "1")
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
    void committedSearchAndSettingsChangesReturnOnceEvenIfAnAfterCommitCallbackThrows() throws Exception {
        for (String action : List.of("system:log:login:query", "settings:log:retention")) {
            AuditFault.injected = false;
            AuditFault.loseCommit = action;
            try {
                var response = action.endsWith(":query")
                        ? call("GET", "/api/log/login/list?current=1&size=10&__operationLogQuery=true", token, null)
                        : call("PUT", "/api/settings/log/retention", token, "{\"retentionDays\":180}");
                assertThat(AuditFault.injected).as(action).isTrue();
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE trace_id=?")
                        .param(trace(response)).query(String.class).list()).containsExactly("OK");
            } finally { AuditFault.loseCommit = null; }
        }
    }

    @Test
    void failedAuditCannotMaskAnInvalidRetentionPeriod() throws Exception {
        AuditFault.rejectFailure = true;
        try {
            var response = call("PUT", "/api/settings/log/retention", token, "{\"retentionDays\":179}");
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(json.readTree(response.body()).path("code").asInt()).isEqualTo(14001);
        } finally { AuditFault.rejectFailure = false; }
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
        for (String kind : List.of("login", "api")) {
            assertThat(jdbc.sql("SELECT creator_id=account_id AND creator_name='audit-owner' FROM freesia.sys_"
                    + kind + "_log WHERE trace_id=?").param(trace(session)).query(Boolean.class).single()).isTrue();
        }
        var failure = login("audit-owner", "invalid-passphrase");
        var failedLogin = record("login", failure);
        assertThat(failedLogin.path("result").asInt()).isZero();
        assertThat(jdbc.sql("SELECT creator_id IS NULL AND creator_name='System' FROM freesia.sys_login_log WHERE trace_id=?")
                .param(trace(failure)).query(Boolean.class).single()).isTrue();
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
        assertThat(jdbc.sql("SELECT creator_id=actor_id AND creator_name='audit-owner' FROM freesia.sys_operation_log WHERE trace_id=?")
                .param(trace(read)).query(Boolean.class).single()).isTrue();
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
        var jump = list(token, "login", "sessionId=" + sid + "&current=2&size=1");
        assertThat(jump.path("records")).isEqualTo(next.path("records"));
        assertThat(jump.path("total")).isEqualTo(first.path("total"));
        var beyond = list(token, "login", "sessionId=" + sid + "&current=3&size=1");
        assertThat(beyond.path("records").isEmpty()).isTrue();
        assertThat(beyond.path("total")).isEqualTo(first.path("total"));
        var filtered = list(token, "api", "httpStatus=401&businessCode=10003&requestMethod=GET&traceId=" + trace(denied));
        assertThat(filtered.path("total").asInt()).isOne();
        assertThat(data(call("GET", "/api/log/api/http-statuses", token, null)).toString()).contains("401");
        for (String bad : List.of("eventTimeStart=invalid", "size=201", "cursor=!", "result=5")) {
            assertThat(call("GET", "/api/log/login/list?" + bad, token, null).statusCode()).isEqualTo(400);
        }
    }

    @Test
    void devicesAndLogsLocalizeTheSameSnapshotWithoutRewritingIt() throws Exception {
        var login = ownerLogin();
        String access = data(login).path("token").asString();
        String id = record("login", login).path("id").asString();
        jdbc.sql("""
                UPDATE freesia.sys_login_log SET country_code='US',country_name='United States',
                    province_name='California',city_name='Los Angeles' WHERE trace_id=?
                """).param(trace(login)).update();
        for (String language : List.of("zh-CN", "en-US")) {
            boolean zh = language.startsWith("zh");
            var devices = data(call("GET", "/api/account/security/devices", access, null, language));
            var logs = data(call("GET", "/api/log/login/list?traceId=" + trace(login), access, null, language));
            var detail = data(call("GET", "/api/log/login/" + id, access, null, language));
            for (var row : List.of(logs.path("records").get(0), detail)) {
                var names = row.path("locationI18n");
                assertThat(names.path("en").path("city").asString()).isEqualTo("Los Angeles");
                assertThat(names.path("zh").path("city").asString()).isEqualTo("洛杉矶");
            }
            for (var row : List.of(devices.get(0), logs.path("records").get(0), detail)) {
                assertThat(row.path("countryName").asString()).isEqualTo(zh ? "美国" : "United States");
                assertThat(row.path("provinceName").asString()).isEqualTo(zh ? "加利福尼亚州" : "California");
                assertThat(row.path("cityName").asString()).isEqualTo(zh ? "洛杉矶" : "Los Angeles");
            }
        }
        assertThat(jdbc.sql("SELECT city_name FROM freesia.sys_login_log WHERE trace_id=?")
                .param(trace(login)).query(String.class).single()).isEqualTo("Los Angeles");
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
    void archivePeriodsUseLocalCalendarBoundariesAndIncludeTheLastSecond() {
        var from = LocalDateTime.parse("2024-03-10T00:00:00");
        var period = new ArchivePeriod(from, from.plusDays(1).minusSeconds(1), "America/New_York");
        var spring = period.resolve(null);
        assertThat(Duration.between(spring.start(), spring.end())).isEqualTo(Duration.ofHours(23));
        assertThat(period.resolve("Asia/Kathmandu").start().toString()).isEqualTo("2024-03-09T18:15:00Z");
        var repeated = LocalDateTime.parse("2024-11-03T01:30:00");
        var fall = new ArchivePeriod(repeated, repeated, "America/New_York").resolve(null);
        assertThat(Duration.between(fall.start(), fall.end())).isEqualTo(Duration.ofHours(1).plusSeconds(1));
        assertThatThrownBy(() -> new ArchivePeriod(from.plusHours(2),
                from.plusHours(3), "America/New_York").resolve(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void suppressedPolicyWritesCannotProduceSuccessfulSettingsAudits() throws Exception {
        jdbc.sql("CREATE FUNCTION skip_policy() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END; $$").update();
        jdbc.sql("CREATE TRIGGER skip_policy BEFORE UPDATE ON freesia.sys_log_policy FOR EACH ROW EXECUTE FUNCTION skip_policy()").update();
        try {
            for (var change : Map.of("retention", "{\"retentionDays\":180}",
                    "cleanup", "{\"cleanupDays\":200,\"cleanupEnabled\":false}",
                    "archive", "{\"autoArchive\":false}").entrySet()) {
                var response = call("PUT", "/api/settings/log/" + change.getKey(), token, change.getValue());
                assertWriteRejected(response, "FAILED");
            }
        } finally {
            jdbc.sql("DROP FUNCTION skip_policy() CASCADE").update();
        }
    }

    private void assertWriteRejected(HttpResponse<String> response, String outcome) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(503);
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE trace_id=?")
                .param(trace(response)).query(String.class).list()).containsExactly(outcome);
    }

    @Test
    void manualRetryRejectsAnEmptyWindowOnlyBeforeAnyProgress() throws Exception {
        String archives = "/api/log/archives";
        String at = "2024-01-10T12:00:00";
        var previous = archiveQueries.policy(false);
        var config = data(call("GET", "/api/settings/log", token, null)).at("/destinations/0/id").asString();
        UUID id = null;
        try {
            jdbc.sql("UPDATE freesia.sys_log_policy SET config_id=?").param(UUID.fromString(config)).update();
            jdbc.sql("""
                    INSERT INTO freesia.sys_login_log(event_type,result,outcome_code,client_ip,event_time,created_at)
                    SELECT 'LOGIN',1,'RETRY_FIXTURE','127.0.0.1',now(),? FROM generate_series(1,2)
                    """).param(LocalDateTime.parse(at).atOffset(java.time.ZoneOffset.UTC)).update();
            String preview = archives + "/preview?kind=login&from=" + at + "&to=" + at + "&deviceTimeZone=UTC";
            assertThat(data(call("GET", preview, token, null)).path("count").asLong()).isEqualTo(2);
            String body = json.writeValueAsString(Map.of("kind", "login", "from", at, "to", at,
                    "deviceTimeZone", "UTC", "configId", config));
            id = UUID.fromString(data(call("POST", archives, token, body)).asString());
            assertThat(archiveQueries.job(id).expected()).isEqualTo(2);

            String retry = archives + "/" + id + "/retry";
            String fail = "UPDATE freesia.sys_log_archive SET state='FAILED',failure='WRITE',finished_at=now() WHERE id=?";
            jdbc.sql(fail).param(id).update();
            data(call("POST", retry, token, null));
            assertThat(archiveQueries.job(id).state()).isEqualTo("QUEUED");

            jdbc.sql(fail).param(id).update();
            jdbc.sql("DELETE FROM freesia.sys_login_log WHERE outcome_code='RETRY_FIXTURE'").update();
            var failed = archiveQueries.job(id);
            var rejected = call("POST", retry, token, null);
            assertThat(rejected.statusCode()).isEqualTo(409);
            assertThat(json.readTree(rejected.body()).path("code").asInt()).isEqualTo(14004);
            assertThat(archiveQueries.job(id)).isEqualTo(failed);
            assertThat(jdbc.sql("""
                    SELECT outcome_code FROM freesia.sys_operation_log WHERE action='system:log:archive:retry'
                        AND target_type='LOG_ARCHIVE' AND target_id=? AND trace_id=? AND result=0
                    """).params(id.toString(), trace(rejected)).query(String.class).list()).containsExactly("ARCHIVE_EMPTY");

            jdbc.sql("UPDATE freesia.sys_log_archive SET processed=1 WHERE id=?").param(id).update();
            data(call("POST", retry, token, null));
            var resumed = archiveQueries.job(id);
            assertThat(resumed.state()).isEqualTo("QUEUED");
            assertThat(resumed.processed()).isOne();
            assertThat(resumed.retryCount()).isEqualTo(2);
        } finally {
            if (id != null) jdbc.sql("DELETE FROM freesia.sys_log_archive WHERE id=?").param(id).update();
            jdbc.sql("DELETE FROM freesia.sys_login_log WHERE outcome_code='RETRY_FIXTURE'").update();
            jdbc.sql("UPDATE freesia.sys_log_policy SET config_id=?").param(previous.configId()).update();
        }
    }

    @Test
    void privateArchiveMustPassReadBackBeforeExpiredRowsCanBeRemoved() throws Exception {
        String settings = "/api/settings/log";
        String archives = "/api/log/archives";
        assertThat(data(call("GET", settings, token, null)).path("policy").path("retentionDays").asInt()).isEqualTo(180);
        assertThat(call("PUT", settings + "/retention", token, "{\"retentionDays\":179}").statusCode()).isNotEqualTo(200);
        assertThat(call("PUT", settings + "/cleanup", token, "{\"cleanupDays\":180,\"cleanupEnabled\":true}").statusCode()).isNotEqualTo(200);
        assertThat(call("PUT", settings + "/archive", token, "{\"autoArchive\":true}").statusCode()).isEqualTo(409);
        var today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        assertThat(data(call("GET", settings, token, null)).path("nextCleanupAt").asString()).endsWith("T03:00:00Z");
        assertThat(call("GET", archives + "/preview?kind=login&deviceTimeZone=UTC&from=" + today + "T00:00:00&to="
                + today + "T01:00:00", token, null).statusCode()).isEqualTo(400);
        String config = data(call("POST", "/api/file-config/create", token,
                json.writeValueAsString(Map.of("name", "archives", "storage", 1, "config", "{}")))).asString();
        data(call("PUT", settings + "/archive", token, json.writeValueAsString(Map.of("configId", config, "autoArchive", true))));
        var day = today.minusDays(1);
        var old = day.minusDays(190);
        var id = UUID.fromString(record("login", ownerLogin()).path("id").asString());
        var safe = UUID.fromString(record("login", ownerLogin()).path("id").asString());
        String move = "UPDATE freesia.sys_login_log SET created_at=? WHERE id=?";
        jdbc.sql(move).param(old.atStartOfDay().atOffset(java.time.ZoneOffset.UTC)).param(id).update();
        jdbc.sql(move).param(day.minusDays(181).atTime(3, 0).atOffset(java.time.ZoneOffset.UTC)).param(safe).update();
        String local = old + "T08:00:00";
        String query = archives + "/preview?kind=login&from=" + local + "&to=" + local + "&deviceTimeZone=UTC";
        assertThat(data(call("GET", query, token, null)).path("count").asInt()).isZero();
        assertThat(data(call("GET", query.replace("UTC", "Asia/Shanghai"), token, null)).path("count").asInt()).isOne();
        assertThat(call("GET", query.replace("UTC", "Bad/Zone"), token, null).statusCode()).isEqualTo(400);
        data(call("PUT", "/api/account/time-zone", token, "{\"timeZone\":\"Asia/Shanghai\"}"));
        assertThat(data(call("GET", query, token, null)).path("count").asInt()).isOne();
        String body = json.writeValueAsString(Map.of("kind", "login", "from", local, "to", local,
                "deviceTimeZone", "UTC", "configId", config));
        jdbc.sql("CREATE FUNCTION skip_job() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END; $$").update();
        jdbc.sql("CREATE TRIGGER skip_job BEFORE INSERT ON freesia.sys_log_archive FOR EACH ROW EXECUTE FUNCTION skip_job()").update();
        try {
            assertWriteRejected(call("POST", archives, token, body), "SERVICE_UNAVAILABLE");
            assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_log_archive").query(Integer.class).single()).isZero();
        } finally {
            jdbc.sql("DROP FUNCTION skip_job() CASCADE").update();
        }
        String job = archives + "/" + data(call("POST", archives, token, body)).asString();
        var submitted = data(call("GET", job, token, null)).path("job");
        assertThat(submitted.path("retryCount").asInt(-1)).isZero();
        assertThat(submitted.hasNonNull("startedAt")).isFalse();
        assertThat(submitted.path("startAt").asString()).isEqualTo(old + "T00:00:00Z");
        assertThat(submitted.path("endAt").asString()).isEqualTo(old + "T00:00:01Z");
        assertThat(data(call("GET", query, token, null)).path("busy").asBoolean()).isTrue();
        assertThat(call("POST", archives, token, body).statusCode()).isEqualTo(409);
        worker.runNext();
        var detail = data(call("GET", job, token, null));
        assertThat(detail.path("job").path("state").asString()).as(detail.toString()).isEqualTo("DONE");
        assertThat(data(call("GET", archives + "?current=1&size=10&mode=MANUAL", token, null)).path("total").asInt()).isOne();
        assertThat(data(call("GET", query, token, null)).path("count").asInt()).isZero();
        assertThat(call("POST", archives, token, body).statusCode()).isNotEqualTo(200);
        data(call("PUT", "/api/account/time-zone", token, "{\"timeZone\":null}"));
        String root = data(call("GET", "/api/organization/tree", token, null)).get(0).path("id").asString();
        String role = createRole("ARCHIVE_READER", "SELF", List.of("system:log:archive:query", "system:log:archive:download"));
        member("archive-reader", createOrganization(root, "ARCHIVE", "Archive"), role);
        String reader = data(login("archive-reader", "member-only")).path("token").asString();
        assertThat(data(call("GET", archives, reader, null)).path("total").asInt()).isZero();
        assertThat(call("GET", job, reader, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", job + "/download?part=1", reader, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", job + "/download?part=999", token, null).statusCode()).isEqualTo(404);
        assertThat(call("GET", query, reader, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", settings, reader, null).statusCode()).isEqualTo(403);
        var object = UUID.fromString(detail.path("volumes").get(0).path("objectId").asString());
        assertThat(jdbc.sql("""
                SELECT bool_and(a.creator_name='audit-owner' AND a.creator_id=a.actor_id
                    AND (a.creator_id,a.creator_name) IS NOT DISTINCT FROM (v.creator_id,v.creator_name)
                    AND (a.creator_id,a.creator_name) IS NOT DISTINCT FROM (o.creator_id,o.creator_name)
                    AND (a.creator_id,a.creator_name) IS NOT DISTINCT FROM (c.creator_id,c.creator_name)
                    AND (a.creator_id,a.creator_name) IS NOT DISTINCT FROM (b.creator_id,b.creator_name))
                FROM freesia.sys_log_volume v JOIN freesia.sys_log_archive a ON a.id=v.archive_id
                JOIN freesia.sys_log_coverage c ON c.object_id=v.object_id
                JOIN freesia.sys_file_object o ON o.id=v.object_id
                JOIN freesia.sys_file_content b ON b.object_id=o.id WHERE o.id=?
                """).param(object).query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_file WHERE object_id=?").param(object).query(Integer.class).single()).isZero();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + job + "/download?part=1"))
                .header("Authorization", token).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        String archiveId = submitted.path("id").asString();
        assertThat(jdbc.sql("""
                SELECT username || ':' || outcome_code FROM freesia.sys_operation_log
                WHERE action='system:log:archive:download' AND target_type='LOG_ARCHIVE' AND target_id=? ORDER BY id
                """).param(archiveId).query(String.class).list()).containsExactly(
                        "archive-reader:FORBIDDEN", "audit-owner:NOT_FOUND", "audit-owner:OK");
        String filter = "targetType=LOG_ARCHIVE&targetId=" + archiveId + "&operationType=DOWNLOAD";
        assertThat(call("GET", "/api/log/operation/list?" + filter, reader, null).statusCode()).isEqualTo(403);
        var downloads = list(token, "operation", filter).path("records");
        assertThat(downloads.size()).isEqualTo(3);
        for (var row : downloads) {
            assertThat(row.has("operationContext")).isFalse();
            String url = "/api/log/operation/" + row.path("id").asString();
            var operation = data(call("GET", url, token, null));
            if (row.path("result").asInt() == 0) {
                assertThat(operation.has("operationContext")).isFalse();
                continue;
            }
            assertThat(operation.path("operationContext")).isEqualTo(json.valueToTree(Map.of(
                    "mode", "MANUAL", "logKind", "LOGIN", "storageName", "archives", "part", 1, "records", 1,
                    "startAt", old + "T00:00:00Z", "endAt", old + "T00:00:01Z", "expectedRecords", 1, "processedRecords", 1)));
            assertThat(call("GET", url, reader, null).statusCode()).isEqualTo(403);
        }
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(response.body()))) {
            assertThat(zip.getNextEntry().getName()).isEqualTo("logs.jsonl");
            assertThat(new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).contains(id.toString()).doesNotContain(token, "locationI18n");
            assertThat(zip.getNextEntry().getName()).isEqualTo("manifest.json");
            assertThat(json.readTree(zip.readAllBytes()).path("records").asInt()).isOne();
        }
        jdbc.sql("UPDATE freesia.sys_file_content SET content=set_byte(content,0,0) WHERE object_id=?").param(object).update();
        worker.scheduled(day);
        String exists = "SELECT count(*) FROM freesia.sys_login_log WHERE id=?";
        assertThat(jdbc.sql(exists).param(id).query(Integer.class).single()).isOne();
        assertThat(data(call("GET", job, token, null)).path("job").path("state").asString()).isEqualTo("FAILED");
        data(call("POST", job + "/retry", token, null));
        var queued = data(call("GET", job, token, null)).path("job");
        assertThat(queued.path("retryCount").asInt()).isOne();
        assertThat(queued.hasNonNull("retryAt")).isTrue();
        assertThat(queued.hasNonNull("startedAt")).isTrue();
        worker.runNext();
        String cleanup = "system:log:login:cleanup";
        int failures = cleanupFailures(cleanup);
        AuditFault.injected = false;
        AuditFault.loseCommit = cleanup;
        try { worker.scheduled(day); }
        finally { AuditFault.loseCommit = null; }
        assertThat(AuditFault.injected).isTrue();
        assertThat(cleanupFailures(cleanup)).isEqualTo(failures);
        assertThat(jdbc.sql(exists).param(id).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql(exists).param(safe).query(Integer.class).single()).isOne();
        // A late arrival with the same ingestion date is not covered by the previous ZIP.
        jdbc.sql(move).param(old.atStartOfDay().atOffset(java.time.ZoneOffset.UTC)).param(safe).update();
        jdbc.sql("""
                INSERT INTO freesia.sys_login_log(event_type,result,outcome_code,client_ip,event_time,created_at)
                SELECT 'LOGIN',1,'LATE','127.0.0.1',now(),? FROM generate_series(1,1000)
                """).param(old.atStartOfDay().atOffset(java.time.ZoneOffset.UTC)).update();
        worker.scheduled(day);
        assertThat(jdbc.sql(exists).param(safe).query(Integer.class).single()).isOne();
        assertThat(data(call("GET", archives + "?mode=AUTO&state=QUEUED", token, null)).path("total").asInt()).isOne();
        worker.runNext();
        worker.scheduled(day);
        assertThat(jdbc.sql(exists).param(safe).query(Integer.class).single()).isZero();
        var automatic = data(call("GET", archives + "?mode=AUTO&state=DONE", token, null)).path("records").get(0);
        assertThat(automatic.path("processed").asInt()).isEqualTo(1001);
        assertThat(jdbc.sql("""
                SELECT bool_and(a.creator_id IS NULL AND a.creator_name='System' AND v.creator_id IS NULL AND v.creator_name='System')
                FROM freesia.sys_log_archive a JOIN freesia.sys_log_volume v ON a.id=v.archive_id WHERE a.id=?
                """).param(UUID.fromString(automatic.path("id").asString())).query(Boolean.class).single()).isTrue();
        var parts = data(call("GET", archives + "/" + automatic.path("id").asString(), token, null)).path("volumes");
        assertThat(parts.size()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM freesia.sys_login_log WHERE outcome_code='LATE'").query(Integer.class).single()).isZero();
    }

    private int cleanupFailures(String action) {
        return jdbc.sql("SELECT count(*) FROM freesia.sys_operation_log WHERE action=? AND result=0")
                .param(action).query(Integer.class).single();
    }

    @Test
    void archiveHistorySharesOneTargetWithoutRelabelingOtherActionsOrRewritingFacts() throws Exception {
        String id = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO freesia.sys_operation_log(action,target_type,target_id,result,outcome_code,occurred_at)
                VALUES ('system:log:operation:archive-complete','OPERATION_LOG',?,1,'OK',now()),
                       ('system:log:login:archive-failed','LOGIN_LOG',?,0,'FAILED',now()),
                       ('system:log:archive:download','LOG_ARCHIVE',?,1,'OK',now()),
                       ('system:log:archive:retry','LOG_ARCHIVE',?,1,'OK',now()),
                       ('system:log:api:cleanup','API_LOG',?,1,'OK',now()),
                       ('system:file:download','FILE',?,1,'OK',now())
                """).params(id, id, id + ":12", id, id, id + ":12").update();
        String filter = "targetType=LOG_ARCHIVE&targetId=" + id;
        var page = list(token, "operation", filter);
        assertThat(page.path("total").asInt()).isEqualTo(4);
        for (var row : page.path("records")) {
            var detail = data(call("GET", "/api/log/operation/" + row.path("id").asString(), token, null));
            for (var item : List.of(row, detail)) {
                assertThat(item.path("targetId").asString()).isEqualTo(id);
                assertThat(item.has("operationContext")).isFalse();
                assertThat(item.path("targetType").asString()).isEqualTo("LOG_ARCHIVE");
                assertThat(item.has("systemActor") && item.path("systemActor").asBoolean())
                        .isEqualTo(item.path("operationType").asString().equals("ARCHIVE"));
            }
        }
        for (var entry : Map.of("ARCHIVE", 2, "DOWNLOAD", 1, "RETRY", 1, "OTHER", 0).entrySet()) {
            assertThat(list(token, "operation", filter + "&operationType=" + entry.getKey()).path("total").asInt())
                    .isEqualTo(entry.getValue());
        }
        assertThat(list(token, "operation", "targetId=" + id + "&operationType=CLEAN").path("total").asInt()).isOne();
        assertThat(list(token, "operation", "targetId=" + id + ":12&operationType=DOWNLOAD").path("total").asInt()).isOne();
        assertThat(jdbc.sql("SELECT target_type FROM freesia.sys_operation_log WHERE target_id=?")
                .param(id + ":12").query(String.class).list()).containsExactlyInAnyOrder("FILE", "LOG_ARCHIVE");
    }

    @Test
    void filterOptionsDropBlankLabelsAndOutcomesIndependently() throws Exception {
        jdbc.sql("""
                INSERT INTO freesia.sys_operation_log(action,result,outcome_code,occurred_at) VALUES
                ('system: :query',1,'OPTION_ONLY',now()),
                ('system:moduleOnly:query',1,'   ',now()),
                ('system:moduleOnly:update',1,'OPTION_ONLY',now()),
                ('system: :create',1,'SECOND_ONLY',now()),
                ('system:blankCode:query',1,'',now())
                """).update();
        var options = data(call("GET", "/api/log/operation/filter-options", token, null));
        assertThat(options.path("modules").valueStream().map(JsonNode::asString).toList())
                .containsOnlyOnce("moduleOnly", "blankCode").noneMatch(String::isBlank);
        assertThat(options.path("outcomeCodes").valueStream().map(JsonNode::asString).toList())
                .containsOnlyOnce("OPTION_ONLY", "SECOND_ONLY").isSorted().noneMatch(String::isBlank);
    }

    @Test
    void oldAndNewAuditCodesShareFiltersWithoutChangingTheCapturedRows() throws Exception {
        var target = UUID.randomUUID().toString();
        var owner = UUID.fromString(data(call("GET", "/api/account/info", token, null)).path("accountId").asString());
        for (String code : List.of("10102", "VERIFICATION_FAILED", "10012")) {
            jdbc.sql("""
                    INSERT INTO freesia.sys_operation_log(actor_id,action,target_type,target_id,result,outcome_code,occurred_at)
                    VALUES(?, 'system:account:update', ?, ?, 0, ?, now())
                    """).params(owner, code.equals("10102") ? "mail-template" : "MAIL_TEMPLATE", target, code).update();
        }
        for (String filter : List.of("targetType=mail-template&outcomeCode=10102",
                "targetType=MAIL_TEMPLATE&outcomeCode=VERIFICATION_FAILED")) {
            var page = list(token, "operation", "targetId=" + target + "&" + filter);
            assertThat(page.path("total").asInt()).isEqualTo(2);
            var jump = list(token, "operation", "targetId=" + target + "&" + filter + "&current=2&size=1");
            assertThat(jump.at("/records/0")).isEqualTo(page.at("/records/1"));
            for (var row : page.path("records")) {
                assertThat(row.path("targetType").asString()).isEqualTo("MAIL_TEMPLATE");
                assertThat(row.path("outcomeCode").asString()).isEqualTo("VERIFICATION_FAILED");
                var detail = data(call("GET", "/api/log/operation/" + row.path("id").asString(), token, null));
                assertThat(detail.path("outcomeCode").asString()).isEqualTo("VERIFICATION_FAILED");
            }
        }
        var observations = data(call("GET", "/api/log/operation/observations?targetId=" + target, token, null));
        assertThat(observations.valueStream().map(o -> o.path("outcomeCode").asString()).toList())
                .containsExactlyInAnyOrder("10012", "VERIFICATION_FAILED", "VERIFICATION_FAILED");
        var options = data(call("GET", "/api/log/operation/filter-options", token, null)).path("outcomeCodes");
        assertThat(options.valueStream().map(JsonNode::asString).toList()).containsOnlyOnce("VERIFICATION_FAILED")
                .doesNotContain("10102");
        assertThat(jdbc.sql("SELECT outcome_code FROM freesia.sys_operation_log WHERE target_id=? AND target_type='mail-template'")
                .param(target).query(String.class).single()).isEqualTo("10102");
    }

    @Test
    void evenTheAdministratorCannotEraseAuditHistory() throws Exception {
        for (var kind : KINDS) {
            for (var suffix : List.of("clean?confirm=true", "delete-batch?ids=" + java.util.UUID.randomUUID())) {
                assertThat(call("DELETE", "/api/log/" + kind + "/" + suffix, token, null).statusCode()).isIn(404, 405);
            }
        }
    }

    private String member(String name, String org, String role) throws Exception {
        return data(call("POST", "/api/account", token, json.writeValueAsString(Map.of(
                "username", name, "password", "member-only", "organizationId", org, "roleIds", List.of(role))))).asString();
    }

    @Test
    void globalLogsRetainEventSnapshotsAndRequireEachFunction() throws Exception {
        String root = data(call("GET", "/api/organization/tree", token, null)).get(0).path("id").asString();
        String local = createOrganization(root, "AUDIT", "Audit");
        String other = createOrganization(root, "OTHER", "Other");
        var permissions = KINDS.stream().flatMap(kind -> java.util.stream.Stream.of("query", "archive")
                .map(action -> "system:log:" + kind + ":" + action)).toList();
        String orgRole = createRole("AUDIT_ORG", "ORG", permissions);
        String selfRole = createRole("AUDIT_SELF", "SELF", permissions);
        String unrelatedReader = createRole("AUDIT_UNRELATED", "ALL", List.of("system:organization:query"));
        member("local-viewer", local, orgRole);
        member("other-viewer", other, orgRole);
        member("unrelatedReader", local, unrelatedReader);
        String id = member("operator", local, selfRole);
        String here = data(login("local-viewer", "member-only")).path("token").asString();
        String there = data(login("other-viewer", "member-only")).path("token").asString();
        String unrelated = data(login("unrelatedReader", "member-only")).path("token").asString();
        var signed = login("operator", "member-only");
        String operator = data(signed).path("token").asString();
        String sid = record("login", signed).path("sessionId").asString();
        var forbidden = call("GET", "/api/role/list", operator, null);
        assertThat(record("api", forbidden).path("httpStatus").asInt()).isEqualTo(403);
        var anonymous = call("GET", "/api/role/list", null, null);
        record("api", anonymous);
        assertThat(list(here, "api", "traceId=" + trace(anonymous)).path("total").asInt()).isOne();
        var own = call("GET", "/api/log/login/list?sessionId=" + sid, operator, null);
        assertThat(data(own).path("total").asInt()).isOne();
        record("api", ownerLogin());
        var loginOptions = data(call("GET", "/api/log/login/filter-options", operator, null));
        assertThat(loginOptions.path("stages").toString()).contains("password");
        assertThat(loginOptions.path("outcomeCodes").toString()).contains("SUCCESS");
        String options = "/api/log/operation/filter-options";
        assertThat(data(call("GET", options, operator, null)).path("modules").toString()).contains("log");
        assertThat(data(call("GET", options, here, null)).path("outcomeCodes").toString()).contains("OK");
        assertThat(data(call("GET", options, there, null)).path("modules").isEmpty()).isFalse();
        assertThat(call("GET", options, unrelated, null).statusCode()).isEqualTo(403);
        assertThat(list(operator, "operation", "moduleName=lo").path("total").asInt()).isZero();
        assertThat(list(operator, "operation", "moduleName=log&outcomeCode=OK").path("total").asInt()).isPositive();
        for (String kind : KINDS) {
            var row = record(kind, kind.equals("operation") ? own : signed);
            String path = "/api/log/" + kind + "/";
            String rowId = row.path("id").asString();
            String query = "sessionId=" + sid + "&traceId=" + row.path("traceId").asString();
            assertThat(list(operator, kind, query).path("total").asInt()).isOne();
            assertThat(list(here, kind, query).path("total").asInt()).isOne();
            assertThat(list(there, kind, query).path("total").asInt()).isOne();
            assertThat(call("GET", path + rowId, there, null).statusCode()).isEqualTo(200);
            assertThat(call("GET", path + "list", unrelated, null).statusCode()).isEqualTo(403);
            assertDetail(row, call("GET", path + rowId, here, null), BROWSER);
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
            assertThat(list(there, kind, "sessionId=" + sid).path("total").asInt()).isPositive();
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
        try (var connection = DriverManager.getConnection(ENV.url(), ENV.username(), ENV.password());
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
